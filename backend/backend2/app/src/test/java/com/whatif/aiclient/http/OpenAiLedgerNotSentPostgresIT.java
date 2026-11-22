package com.whatif.aiclient.http;

import com.whatif.app.ai.JdbcInterviewCallLedger;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.math.BigDecimal;
import java.net.*;
import java.time.Duration;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** NOT_SENT release on the real ledger. Only the runner's disposable PostgreSQL; all sockets are loopback. */
@Tag("app-it") @TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OpenAiLedgerNotSentPostgresIT {
    DriverManagerDataSource source;JdbcTemplate db;
    static final BigDecimal CAP=new BigDecimal("0.05"),RESERVE=new BigDecimal("0.01");
    static final String FP="a".repeat(64);
    @BeforeAll void start(){
        assertEquals("true",System.getenv("WHATIF_PHASE4A_ISOLATED"));String url=System.getenv("WHATIF_IT_DB_URL");assertNotNull(url);assertTrue(url.matches("jdbc:postgresql://127\\.0\\.0\\.1:(?!5432/)[0-9]+/whatif_it"));
        source=new DriverManagerDataSource(url,System.getenv("WHATIF_IT_DB_USER"),System.getenv("WHATIF_IT_DB_PASSWORD"));db=new JdbcTemplate(source);
        Flyway.configure().dataSource(source).locations("classpath:db/migration/b1","classpath:db/migration/b2").load().migrate();
    }
    @BeforeEach @AfterEach void reset(){if(db!=null)db.execute("TRUNCATE openai_interview_attempt,openai_interview_budget");}
    JdbcInterviewCallLedger store(){return new JdbcInterviewCallLedger(source,new DataSourceTransactionManager(source));}
    InterviewCallLedger.Claim reserve(InterviewCallLedger l,String id){return l.reserve(id,FP,"gpt-6-luna",4,3,CAP,RESERVE);}
    void finish(InterviewCallLedger l,String id,String outcome,String dispatch){l.finish(id,FP,Map.of("outcome",outcome,"usage_known",false,"dispatch",dispatch),PythonInterviewGateway.unavailable(outcome));}
    long used(){return db.queryForObject("SELECT used_calls FROM openai_interview_budget",Long.class);}
    BigDecimal committed(){return db.queryForObject("SELECT committed_usd FROM openai_interview_budget",BigDecimal.class);}
    static int closedPort()throws Exception{try(var s=new ServerSocket(0,1,InetAddress.getLoopbackAddress())){return s.getLocalPort();}}

    @Test void notSentReleasesOnlyThatReservationAndNeverResends(){
        var l=store();assertEquals(InterviewCallLedger.Decision.SEND,reserve(l,"SIM_A").decision());assertEquals(1,used());
        finish(l,"SIM_A","PROVIDER_UNAVAILABLE","NOT_SENT");
        assertEquals(0,used());assertEquals(0,committed().signum());
        var row=db.queryForMap("SELECT state,outcome,committed_usd,result_jsonb::text AS r FROM openai_interview_attempt WHERE simulation_id='SIM_A'");
        assertEquals("FAILED",row.get("state"));assertEquals("NOT_SENT:PROVIDER_UNAVAILABLE",row.get("outcome"));assertEquals(0,((BigDecimal)row.get("committed_usd")).signum());assertNotNull(row.get("r"));
        // Same job: stored answer, no new reservation. New job: next ordinal (no unique-key collision with the released row).
        assertEquals(InterviewCallLedger.Decision.CACHED,reserve(store(),"SIM_A").decision());assertEquals(0,used());
        var b=reserve(store(),"SIM_B");assertEquals(InterviewCallLedger.Decision.SEND,b.decision());assertEquals(2,b.ordinal());assertEquals(1,used());
    }
    @Test void sentOrUncertainFailuresStayCharged(){
        var l=store();reserve(l,"SIM_SENT");finish(l,"SIM_SENT","PROVIDER_UNAVAILABLE","SENT");
        assertEquals(1,used());assertEquals(0,RESERVE.compareTo(committed()));
        assertEquals("UNCERTAIN",db.queryForObject("SELECT state FROM openai_interview_attempt WHERE simulation_id='SIM_SENT'",String.class));
        // A recent UNCERTAIN row quarantines other interviews for 5 minutes (unchanged rule).
        assertEquals(InterviewCallLedger.Decision.BUSY,reserve(l,"SIM_MISSING").decision());assertEquals(1,used());
        db.update("UPDATE openai_interview_attempt SET created_at=now()-interval '6 minutes' WHERE simulation_id='SIM_SENT'");
        // An audit without any dispatch marker (older gateway) is treated as sent: no release.
        assertEquals(InterviewCallLedger.Decision.SEND,reserve(l,"SIM_MISSING").decision());l.finish("SIM_MISSING",FP,Map.of("outcome","INTERVIEW_TIMEOUT","usage_known",false),PythonInterviewGateway.unavailable("INTERVIEW_TIMEOUT"));
        assertEquals(2,used());
    }
    @Test void staleReleasedRowIsNeverRefundedLater(){
        var l=store();reserve(l,"SIM_STALE");db.update("UPDATE openai_interview_attempt SET created_at=now()-interval '6 minutes' WHERE simulation_id='SIM_STALE'");
        reserve(l,"SIM_NEXT");// triggers the 5-minute quarantine release of SIM_STALE
        assertEquals("STALE_SENT_RELEASED",db.queryForObject("SELECT outcome FROM openai_interview_attempt WHERE simulation_id='SIM_STALE'",String.class));
        finish(l,"SIM_STALE","PROVIDER_UNAVAILABLE","NOT_SENT");
        assertEquals(2,used());assertEquals("UNCERTAIN",db.queryForObject("SELECT state FROM openai_interview_attempt WHERE simulation_id='SIM_STALE'",String.class));
    }
    @Test void completedCallsStillExhaustTheThreeCallCap(){
        var l=store();
        for(String id:List.of("SIM_N1","SIM_N2")){reserve(l,id);finish(l,id,"PROVIDER_UNAVAILABLE","NOT_SENT");}
        for(String id:List.of("SIM_C1","SIM_C2","SIM_C3")){assertEquals(InterviewCallLedger.Decision.SEND,reserve(l,id).decision());
            l.finish(id,FP,Map.of("outcome","COMPLETED","usage_known",true,"prompt_tokens",100L,"completion_tokens",200L,"estimated_cost_usd",new BigDecimal("0.00011"),"dispatch","SENT"),PythonInterviewGateway.unavailable("NOT_REQUESTED"));}
        assertEquals(3,used());assertEquals(InterviewCallLedger.Decision.BUDGET_LIMIT,reserve(l,"SIM_C4").decision());
        // A forged NOT_SENT on a completed row cannot reopen the cap.
        finish(l,"SIM_C1","PROVIDER_UNAVAILABLE","NOT_SENT");assertEquals(3,used());
    }
    /** One COMPLETED call first, so a double decrement would be visible (greatest(0,..) cannot hide it). */
    void oneCompletedCall(InterviewCallLedger l){reserve(l,"SIM_DONE");l.finish("SIM_DONE",FP,Map.of("outcome","COMPLETED","usage_known",true,"prompt_tokens",100L,"completion_tokens",200L,"estimated_cost_usd",new BigDecimal("0.00011"),"dispatch","SENT"),PythonInterviewGateway.unavailable("NOT_REQUESTED"));}
    String state(String id){return db.queryForObject("SELECT state FROM openai_interview_attempt WHERE simulation_id=?",String.class,id);}

    @Test void duplicateNotSentFinishReleasesOnce(){
        var l=store();oneCompletedCall(l);reserve(l,"SIM_DUP");assertEquals(2,used());
        finish(l,"SIM_DUP","PROVIDER_UNAVAILABLE","NOT_SENT");finish(store(),"SIM_DUP","PROVIDER_UNAVAILABLE","NOT_SENT");
        assertEquals(1,used());assertEquals(0,new BigDecimal("0.00011").compareTo(committed()));assertEquals("FAILED",state("SIM_DUP"));
    }
    @Test void otherFingerprintCannotReleaseOrChangeTheRow(){
        var l=store();oneCompletedCall(l);reserve(l,"SIM_FP");
        l.finish("SIM_FP","b".repeat(64),Map.of("outcome","PROVIDER_UNAVAILABLE","usage_known",false,"dispatch","NOT_SENT"),PythonInterviewGateway.unavailable("PROVIDER_UNAVAILABLE"));
        assertEquals(2,used());assertEquals("SENT",state("SIM_FP"));
    }
    @Test void concurrentNotSentFinishesReleaseExactlyOnce()throws Exception{
        var l=store();oneCompletedCall(l);reserve(l,"SIM_RACE");
        var start=new java.util.concurrent.CyclicBarrier(4);var pool=java.util.concurrent.Executors.newFixedThreadPool(4);
        try{var futures=new ArrayList<java.util.concurrent.Future<?>>();
            for(int i=0;i<4;i++)futures.add(pool.submit(()->{start.await();try{finish(store(),"SIM_RACE","PROVIDER_UNAVAILABLE","NOT_SENT");}catch(RuntimeException lockTimeout){/* a loser may time out; never refunds */}return null;}));
            for(var f:futures)f.get(20,java.util.concurrent.TimeUnit.SECONDS);
        }finally{pool.shutdownNow();}
        assertEquals(1,used());assertEquals("FAILED",state("SIM_RACE"));
        assertEquals(1,db.queryForObject("SELECT count(*) FROM openai_interview_attempt WHERE simulation_id='SIM_RACE'",Long.class));
    }
    @Test void operatorReleaseRacingAFinishNeverRefundsTwice()throws Exception{
        // OPENAI_INTERVIEW.md manual procedure: UPDATE ... SET state='FAILED' without touching the budget row.
        var l=store();oneCompletedCall(l);reserve(l,"SIM_OP");
        try(var op=source.getConnection()){op.setAutoCommit(false);
            try(var st=op.prepareStatement("UPDATE openai_interview_attempt SET state='FAILED',outcome='SENT_NO_FINISH;OPERATOR_RELEASED' WHERE simulation_id='SIM_OP' AND state IN ('SENT','UNCERTAIN')")){assertEquals(1,st.executeUpdate());}
            var finisher=java.util.concurrent.CompletableFuture.runAsync(()->{try{finish(store(),"SIM_OP","PROVIDER_UNAVAILABLE","NOT_SENT");}catch(RuntimeException lockTimeout){/* no refund either way */}});
            Thread.sleep(300);op.commit();finisher.get(10,java.util.concurrent.TimeUnit.SECONDS);
        }
        assertEquals(2,used());assertEquals("SENT_NO_FINISH;OPERATOR_RELEASED",db.queryForObject("SELECT outcome FROM openai_interview_attempt WHERE simulation_id='SIM_OP'",String.class));
    }
    @Test void gatewayWithRealLedgerKeepsBudgetThroughRefusalsThenStopsAtThree()throws Exception{
        var refused=new OpenAiInterviewGateway(URI.create("http://127.0.0.1:"+closedPort()+"/v1/chat/completions"),"synthetic-only","gpt-6-luna",Duration.ofSeconds(6),3,r->{}).withLedger(store());
        for(int i=0;i<4;i++)assertEquals("PROVIDER_UNAVAILABLE",refused.obtain(OpenAiInterviewGatewayTest.withId(OpenAiInterviewGatewayTest.expected(true,4),"SIM_DOWN_"+i),Duration.ofSeconds(10)).path("reason_code").asString());
        assertEquals(0,used());assertEquals(0,committed().signum());
        try(var server=new FakeAiServer()){server.handler=r->FakeAiServer.Reply.json(200,OpenAiInterviewGatewayTest.response(4).toString());
            var ok=new OpenAiInterviewGateway(server.baseUrl(),"synthetic-only","gpt-6-luna",Duration.ofSeconds(6),3,r->{}).withLedger(store());
            for(int i=0;i<3;i++)assertEquals("COMPLETED",ok.obtain(OpenAiInterviewGatewayTest.withId(OpenAiInterviewGatewayTest.expected(true,4),"SIM_UP_"+i),Duration.ofSeconds(10)).path("status").asString());
            assertEquals("BUDGET_LIMIT",ok.obtain(OpenAiInterviewGatewayTest.withId(OpenAiInterviewGatewayTest.expected(true,4),"SIM_UP_3"),Duration.ofSeconds(10)).path("reason_code").asString());
            assertEquals(3,server.calls());assertEquals(3,used());
        }
    }
}
