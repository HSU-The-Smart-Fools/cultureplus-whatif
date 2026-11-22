package com.whatif.app.ai;

import com.whatif.aiclient.http.InterviewCallLedger;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.Map;

/** Short independent transactions; no connection/row lock is held during the paid HTTP request. */
@Repository
public class JdbcInterviewCallLedger implements InterviewCallLedger {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    public JdbcInterviewCallLedger(DataSource source,PlatformTransactionManager manager){
        jdbc=new JdbcTemplate(source);tx=new TransactionTemplate(manager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setTimeout(2);
    }
    public Claim reserve(String id,String fingerprint,String model,int people,int calls,BigDecimal ceiling,BigDecimal reserve){
        return tx.execute(status->{
            jdbc.execute("SET LOCAL lock_timeout='1000ms'");
            jdbc.update("INSERT INTO openai_interview_budget(budget_id,max_calls,max_cost_usd) VALUES(1,3,0.05) ON CONFLICT DO NOTHING");
            jdbc.queryForObject("SELECT budget_id FROM openai_interview_budget WHERE budget_id=1 FOR UPDATE",Integer.class);
            // A lease is not proof that the provider stopped. Keep the full reservation, never resend,
            // and quarantine uncertain calls for 5 minutes (HTTP limit <=120s + scheduling margin).
            // All transitions/claims serialize on the same budget row, including after a restart.
            jdbc.update("UPDATE openai_interview_attempt SET state='UNCERTAIN',outcome='STALE_SENT_RELEASED',finished_at=now() WHERE state='SENT' AND created_at <= now()-interval '5 minutes'");
            var existing=jdbc.queryForList("SELECT fingerprint,ordinal,result_jsonb::text AS result FROM openai_interview_attempt WHERE simulation_id=?",id);
            if(!existing.isEmpty()){
                var row=existing.getFirst();if(!fingerprint.equals(row.get("fingerprint")))return new Claim(Decision.CONFLICT,0,null);
                var value=row.get("result");return new Claim(value==null?Decision.ALREADY_SENT:Decision.CACHED,((Number)row.get("ordinal")).longValue(),value==null?null:JSON.readTree(value.toString()));
            }
            if(jdbc.queryForObject("SELECT count(*) FROM openai_interview_attempt WHERE state='SENT' OR (state='UNCERTAIN' AND created_at > now()-interval '5 minutes')",Long.class)>0)return new Claim(Decision.BUSY,0,null);
            jdbc.update("UPDATE openai_interview_budget SET max_calls=least(max_calls,?),max_cost_usd=least(max_cost_usd,?) WHERE budget_id=1",calls,ceiling);
            var row=jdbc.queryForMap("SELECT * FROM openai_interview_budget WHERE budget_id=1");
            long used=((Number)row.get("used_calls")).longValue();var committed=(BigDecimal)row.get("committed_usd");
            if(used>=((Number)row.get("max_calls")).longValue()||committed.add(reserve).compareTo((BigDecimal)row.get("max_cost_usd"))>0)return new Claim(Decision.BUDGET_LIMIT,0,null);
            // Attempt ordinals are never reused, even after a NOT_SENT release lowered used_calls.
            long ordinal=jdbc.queryForObject("SELECT coalesce(max(ordinal),0)+1 FROM openai_interview_attempt",Long.class);
            jdbc.update("INSERT INTO openai_interview_attempt(simulation_id,fingerprint,model,n_personas,ordinal,state,reserve_usd,committed_usd) VALUES(?,?,?,?,?,'SENT',?,?)",id,fingerprint,model,people,ordinal,reserve,reserve);
            jdbc.update("UPDATE openai_interview_budget SET used_calls=used_calls+1,committed_usd=committed_usd+? WHERE budget_id=1",reserve);
            return new Claim(Decision.SEND,ordinal,null);
        });
    }
    public void finish(String id,String fingerprint,Map<String,Object> audit,tools.jackson.databind.JsonNode result){
        tx.executeWithoutResult(status->{
            jdbc.execute("SET LOCAL lock_timeout='1000ms'");
            jdbc.queryForObject("SELECT budget_id FROM openai_interview_budget WHERE budget_id=1 FOR UPDATE",Integer.class);
            var rows=jdbc.queryForList("SELECT state,outcome,committed_usd FROM openai_interview_attempt WHERE simulation_id=? AND fingerprint=? FOR UPDATE",id,fingerprint);
            if(rows.isEmpty()||!("SENT".equals(rows.getFirst().get("state"))||("UNCERTAIN".equals(rows.getFirst().get("state"))&&"STALE_SENT_RELEASED".equals(rows.getFirst().get("outcome")))))return;
            var old=(BigDecimal)rows.getFirst().get("committed_usd");boolean known=Boolean.TRUE.equals(audit.get("usage_known"))&&audit.get("estimated_cost_usd") instanceof Number;
            var next=known?new BigDecimal(audit.get("estimated_cost_usd").toString()).setScale(8,java.math.RoundingMode.CEILING):old;
            String outcome=String.valueOf(audit.getOrDefault("outcome","PROVIDER_UNAVAILABLE"));
            // Provably unsent (the gateway never handed the body to the HTTP client): give back this one reservation.
            // Only a live SENT row qualifies; stale/uncertain rows and anything with usage stay charged. The row and its
            // public result remain, so the same simulation is answered from the ledger and is never re-sent.
            if("NOT_SENT".equals(audit.get("dispatch"))&&"SENT".equals(rows.getFirst().get("state"))&&!known&&!outcome.equals("COMPLETED")&&result!=null){
                jdbc.update("UPDATE openai_interview_attempt SET state='FAILED',usage_known=false,committed_usd=0,outcome=?,result_jsonb=cast(? AS jsonb),finished_at=now() WHERE simulation_id=? AND fingerprint=? AND state='SENT'",
                    left("NOT_SENT:"+outcome),result.toString(),id,fingerprint);
                jdbc.update("UPDATE openai_interview_budget SET used_calls=greatest(0,used_calls-1),committed_usd=greatest(0,committed_usd-?) WHERE budget_id=1",old);
                return;
            }
            String state=outcome.equals("COMPLETED")?"COMPLETED":result==null||outcome.equals("INTERVIEW_TIMEOUT")||outcome.equals("PROVIDER_UNAVAILABLE")?"UNCERTAIN":"FAILED";
            jdbc.update("UPDATE openai_interview_attempt SET state=?,usage_known=?,prompt_tokens=?,completion_tokens=?,estimated_cost_usd=?,committed_usd=?,outcome=?,result_jsonb=cast(? AS jsonb),finished_at=now() WHERE simulation_id=? AND fingerprint=? AND (state='SENT' OR (state='UNCERTAIN' AND outcome='STALE_SENT_RELEASED'))",
                state,known,audit.get("prompt_tokens"),audit.get("completion_tokens"),known?next:null,next,outcome,result==null?null:result.toString(),id,fingerprint);
            jdbc.update("UPDATE openai_interview_budget SET committed_usd=greatest(0,committed_usd+?) WHERE budget_id=1",next.subtract(old));
        });
    }
    private static String left(String text){return text.length()<=80?text:text.substring(0,80);}
}
