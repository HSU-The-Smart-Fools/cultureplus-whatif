package com.whatif.aiclient.http;
import tools.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.*;
/** Unit-test only. Production always uses the PostgreSQL component. Mirrors its NOT_SENT release rule. */
final class TestInterviewLedger implements InterviewCallLedger {
    record Entry(String fingerprint,long ordinal,JsonNode result,boolean counted){}
    private final Map<String,Entry> rows=new HashMap<>();
    private long nextOrdinal=1;
    public synchronized Claim reserve(String id,String hash,String model,int people,int max,BigDecimal cap,BigDecimal reserve){
        var old=rows.get(id);if(old!=null)return new Claim(!hash.equals(old.fingerprint)?Decision.CONFLICT:old.result==null?Decision.ALREADY_SENT:Decision.CACHED,old.ordinal,old.result);
        if(used()>=max)return new Claim(Decision.BUDGET_LIMIT,0,null);
        long ordinal=nextOrdinal++;rows.put(id,new Entry(hash,ordinal,null,true));return new Claim(Decision.SEND,ordinal,null);
    }
    public synchronized void finish(String id,String hash,Map<String,Object> audit,JsonNode result){var old=rows.get(id);
        boolean release=old.counted&&old.result==null&&"NOT_SENT".equals(audit.get("dispatch"))&&!"COMPLETED".equals(audit.get("outcome"))&&result!=null;
        rows.put(id,new Entry(hash,old.ordinal,result,old.counted&&!release));}
    synchronized long used(){return rows.values().stream().filter(Entry::counted).count();}
}
