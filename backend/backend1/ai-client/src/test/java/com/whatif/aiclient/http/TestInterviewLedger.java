package com.whatif.aiclient.http;
import tools.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.*;
/** Unit-test only. Production always uses the PostgreSQL component. */
final class TestInterviewLedger implements InterviewCallLedger {
    record Entry(String fingerprint,long ordinal,JsonNode result){}
    private final Map<String,Entry> rows=new HashMap<>();
    public synchronized Claim reserve(String id,String hash,String model,int people,int max,BigDecimal cap,BigDecimal reserve){
        var old=rows.get(id);if(old!=null)return new Claim(!hash.equals(old.fingerprint)?Decision.CONFLICT:old.result==null?Decision.ALREADY_SENT:Decision.CACHED,old.ordinal,old.result);
        if(rows.size()>=max)return new Claim(Decision.BUDGET_LIMIT,0,null);
        rows.put(id,new Entry(hash,rows.size()+1,null));return new Claim(Decision.SEND,rows.size(),null);
    }
    public synchronized void finish(String id,String hash,Map<String,Object> audit,JsonNode result){var old=rows.get(id);rows.put(id,new Entry(hash,old.ordinal,result));}
}
