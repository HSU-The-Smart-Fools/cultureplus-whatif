package com.whatif.aiclient.http;

import com.whatif.app.ai.JdbcInterviewCallLedger;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.core.io.ClassPathResource;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** Only the runner's disposable PostgreSQL. All HTTP responses and keys are synthetic. */
@Tag("app-it") @TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OpenAiLedgerPostgresIT {
    DriverManagerDataSource source;JdbcTemplate db;
    static final BigDecimal CAP=new BigDecimal("0.05"),RESERVE=new BigDecimal("0.01");
    @BeforeAll void start(){
        assertEquals("true",System.getenv("WHATIF_PHASE4A_ISOLATED"));String url=System.getenv("WHATIF_IT_DB_URL");assertNotNull(url);assertTrue(url.matches("jdbc:postgresql://127\\.0\\.0\\.1:(?!5432/)[0-9]+/whatif_it"));
        source=new DriverManagerDataSource(url,System.getenv("WHATIF_IT_DB_USER"),System.getenv("WHATIF_IT_DB_PASSWORD"));db=new JdbcTemplate(source);
        Flyway.configure().dataSource(source).locations("classpath:db/migration/b1","classpath:db/migration/b2").load().migrate();
        assertEquals("whatif_it",db.queryForObject("select current_database()",String.class));
    }
    @BeforeEach @AfterEach void reset(){if(db!=null)db.execute("TRUNCATE openai_interview_attempt,openai_interview_budget");}
    JdbcInterviewCallLedger store(){return new JdbcInterviewCallLedger(source,new DataSourceTransactionManager(source));}
    InterviewCallLedger.Claim reserve(InterviewCallLedger ledger,String id,int cap){return ledger.reserve(id,"a".repeat(64),"gpt-6-luna",4,cap,CAP,RESERVE);}
    Map<String,Object> done(){return Map.of("outcome","COMPLETED","usage_known",true,"prompt_tokens",100L,"completion_tokens",200L,"estimated_cost_usd",new BigDecimal("0.00011"));}
    void finish(InterviewCallLedger ledger,String id){ledger.finish(id,"a".repeat(64),done(),PythonInterviewGateway.unavailable("NOT_REQUESTED"));}
    OpenAiInterviewGateway gateway(InterviewCallLedger store,FakeAiServer server){return new OpenAiInterviewGateway(server.baseUrl(),"synthetic-only","gpt-6-luna",Duration.ofSeconds(6),3,r->{}).withLedger(store);}
    @Test void restartCannotResetCallCap(){var a=store();assertEquals(InterviewCallLedger.Decision.SEND,reserve(a,"SIM_ONE",1).decision());finish(a,"SIM_ONE");assertEquals(InterviewCallLedger.Decision.BUDGET_LIMIT,reserve(store(),"SIM_TWO",100).decision());assertEquals(1,db.queryForObject("select used_calls from openai_interview_budget",Integer.class));}
    @Test void sameJobConcurrencyHasOneReservation()throws Exception{
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()){var tasks=new ArrayList<Future<InterviewCallLedger.Claim>>();for(int i=0;i<12;i++)tasks.add(pool.submit(()->reserve(store(),"SIM_SHARED",3)));int granted=0;for(var f:tasks)if(f.get().decision()==InterviewCallLedger.Decision.SEND)granted++;assertEquals(1,granted);assertEquals(1,db.queryForObject("select count(*) from openai_interview_attempt",Integer.class));}
    }
    @Test void anotherJobWaitsAndThreeCompletedCallsExhaustCap(){var ledger=store();assertEquals(InterviewCallLedger.Decision.SEND,reserve(ledger,"SIM_1",3).decision());assertEquals(InterviewCallLedger.Decision.BUSY,reserve(store(),"SIM_BUSY",3).decision());finish(ledger,"SIM_1");for(int i=2;i<=3;i++){assertEquals(InterviewCallLedger.Decision.SEND,reserve(store(),"SIM_"+i,3).decision());finish(store(),"SIM_"+i);}assertEquals(InterviewCallLedger.Decision.BUDGET_LIMIT,reserve(store(),"SIM_4",3).decision());}
    @Test void monetaryLimitRefusesBeforeCounting(){var result=store().reserve("SIM_COST","a".repeat(64),"gpt-6-luna",4,3,new BigDecimal("0.001"),RESERVE);assertEquals(InterviewCallLedger.Decision.BUDGET_LIMIT,result.decision());assertEquals(0,db.queryForObject("select used_calls from openai_interview_budget",Integer.class));}
    @Test void finishIsIdempotentAndUsagePersists(){var ledger=store();reserve(ledger,"SIM_USAGE",3);finish(ledger,"SIM_USAGE");finish(store(),"SIM_USAGE");assertEquals(new BigDecimal("0.00011000"),db.queryForObject("select committed_usd from openai_interview_budget",BigDecimal.class));assertEquals(200L,db.queryForObject("select completion_tokens from openai_interview_attempt",Long.class));assertEquals(InterviewCallLedger.Decision.CACHED,reserve(store(),"SIM_USAGE",3).decision());}
    @Test void unknownChargeIsReservedAcrossRestart(){var ledger=store();reserve(ledger,"SIM_UNCERTAIN",3);ledger.finish("SIM_UNCERTAIN","a".repeat(64),Map.of("outcome","INTERVIEW_TIMEOUT","usage_known",false),PythonInterviewGateway.unavailable("INTERVIEW_TIMEOUT"));assertEquals(RESERVE.setScale(8),db.queryForObject("select committed_usd from openai_interview_budget",BigDecimal.class));assertNull(db.queryForObject("select estimated_cost_usd from openai_interview_attempt",BigDecimal.class));assertEquals(InterviewCallLedger.Decision.BUSY,reserve(store(),"SIM_NEW",3).decision());}
    @Test void committedSentSurvivesCrashWithoutAnyHttpRetry(){reserve(store(),"SIM_CRASH",3);assertEquals(InterviewCallLedger.Decision.ALREADY_SENT,reserve(store(),"SIM_CRASH",3).decision());assertEquals(InterviewCallLedger.Decision.BUSY,reserve(store(),"SIM_OTHER",3).decision());}
    @Test void fingerprintConflictDoesNotSpendAgain(){reserve(store(),"SIM_CONFLICT",3);var c=store().reserve("SIM_CONFLICT","b".repeat(64),"gpt-6-luna",8,3,CAP,RESERVE);assertEquals(InterviewCallLedger.Decision.CONFLICT,c.decision());assertEquals(1,db.queryForObject("select used_calls from openai_interview_budget",Integer.class));}
    @Test void independentTransactionCommitsBeforeCallerRollback(){var tx=new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(source));tx.executeWithoutResult(s->{reserve(store(),"SIM_ROLLBACK",3);s.setRollbackOnly();});assertEquals(InterviewCallLedger.Decision.ALREADY_SENT,reserve(store(),"SIM_ROLLBACK",3).decision());}
    @Test void fullHttpResultIsCachedByAnotherClientAfterRestart()throws Exception{
        try(var server=new FakeAiServer()){server.handler=r->FakeAiServer.Reply.json(200,OpenAiInterviewGatewayTest.response(4).toString());var ex=OpenAiInterviewGatewayTest.expected(true,4);var first=gateway(store(),server).obtain(ex,Duration.ofSeconds(10));var second=gateway(store(),server).obtain(ex,Duration.ofSeconds(10));assertEquals("COMPLETED",first.path("status").asString());assertEquals(first,second);assertEquals(1,server.calls());}
    }
    @Test void twoHttpClientsCannotChargeSameJobTwice()throws Exception{
        try(var server=new FakeAiServer();var pool=Executors.newVirtualThreadPerTaskExecutor()){
            server.handler=r->FakeAiServer.Reply.delayed(200,OpenAiInterviewGatewayTest.response(4).toString(),300);var start=new CountDownLatch(1);var tasks=new ArrayList<Future<?>>();for(int i=0;i<8;i++)tasks.add(pool.submit(()->{start.await();gateway(store(),server).obtain(OpenAiInterviewGatewayTest.expected(true,4),Duration.ofSeconds(10));return null;}));start.countDown();for(var task:tasks)task.get();assertEquals(1,server.calls());assertEquals(1,db.queryForObject("select used_calls from openai_interview_budget",Integer.class));
        }
    }
    @Test void bodyTimeoutNeverResendsAfterClientRestart()throws Exception{
        try(var server=new FakeAiServer()){server.handler=r->new FakeAiServer.Reply(200,OpenAiInterviewGatewayTest.response(4).toString(),2000,true);var ex=OpenAiInterviewGatewayTest.expected(true,4);var client=new OpenAiInterviewGateway(server.baseUrl(),"synthetic-only","gpt-6-luna",Duration.ofMillis(500),3,r->{}).withLedger(store());assertEquals("INTERVIEW_TIMEOUT",client.obtain(ex,Duration.ofSeconds(6)).path("reason_code").asString());assertEquals("INTERVIEW_TIMEOUT",gateway(store(),server).obtain(ex,Duration.ofSeconds(10)).path("reason_code").asString());assertEquals(1,server.calls());assertFalse(db.queryForObject("select usage_known from openai_interview_attempt",Boolean.class));}
    }
    @Test void lostAccountingWriteStillFencesSecondDispatch()throws Exception{
        try(var server=new FakeAiServer()){server.handler=r->FakeAiServer.Reply.json(200,OpenAiInterviewGatewayTest.response(4).toString());var delegate=store();InterviewCallLedger broken=new InterviewCallLedger(){public Claim reserve(String id,String hash,String model,int n,int cap,BigDecimal max,BigDecimal reservation){return delegate.reserve(id,hash,model,n,cap,max,reservation);}public void finish(String id,String hash,Map<String,Object> audit,tools.jackson.databind.JsonNode value){throw new IllegalStateException("synthetic accounting failure");}};
            var ex=OpenAiInterviewGatewayTest.expected(true,4);assertEquals("COMPLETED",gateway(broken,server).obtain(ex,Duration.ofSeconds(10)).path("status").asString());assertEquals("INTERVIEW_ALREADY_DISPATCHED",gateway(store(),server).obtain(ex,Duration.ofSeconds(10)).path("reason_code").asString());assertEquals(1,server.calls());}
    }
    @Test void lostHttpResponseDoesNotPostAgainAfterRestart()throws Exception{
        var calls=new java.util.concurrent.atomic.AtomicInteger();var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{calls.incrementAndGet();exchange.getRequestBody().readAllBytes();exchange.close();});server.start();
        try{var uri=java.net.URI.create("http://127.0.0.1:"+server.getAddress().getPort());var ex=OpenAiInterviewGatewayTest.expected(true,4);var first=new OpenAiInterviewGateway(uri,"synthetic","gpt-6-luna",Duration.ofSeconds(6),3,r->{}).withLedger(store()).obtain(ex,Duration.ofSeconds(10));assertEquals("PROVIDER_UNAVAILABLE",first.path("reason_code").asString());var second=new OpenAiInterviewGateway(uri,"synthetic","gpt-6-luna",Duration.ofSeconds(6),3,r->{}).withLedger(store()).obtain(ex,Duration.ofSeconds(10));assertEquals(first,second);assertEquals(1,calls.get());assertEquals("UNCERTAIN",db.queryForObject("select state from openai_interview_attempt",String.class));}
        finally{server.stop(0);}
    }
    @Test void legacyResultsCountWithoutInventingUsage(){
        String schema="llm_upgrade_"+UUID.randomUUID().toString().replace("-","");db.execute("CREATE SCHEMA "+schema);
        var upgradeSource=new DriverManagerDataSource(System.getenv("WHATIF_IT_DB_URL")+"?currentSchema="+schema,System.getenv("WHATIF_IT_DB_USER"),System.getenv("WHATIF_IT_DB_PASSWORD"));var upgraded=new JdbcTemplate(upgradeSource);
        upgraded.execute("CREATE TABLE simulation_result(simulation_id varchar(100),public_result_jsonb jsonb)");
        String json="{\"compatibility_result\":{\"ai_insights\":{\"extensions\":{\"blocks\":{\"interview\":{\"status\":\"COMPLETED\",\"meaningful\":true,\"provider\":\"openai:gpt-6-luna\",\"n_personas\":4}}}}}}";
        for(int i=0;i<3;i++)upgraded.update("insert into simulation_result values(?,cast(? as jsonb))","SIM_LEGACY_"+i,json);
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/b2/V202611170001__b2_openai_interview_ledger.sql")).execute(upgradeSource);
        assertEquals(3,upgraded.queryForObject("select used_calls from openai_interview_budget",Integer.class));assertEquals(0,upgraded.queryForObject("select count(*) from openai_interview_attempt where usage_known",Integer.class));assertEquals(3,upgraded.queryForObject("select count(*) from simulation_result",Integer.class));
        var ledger=new JdbcInterviewCallLedger(upgradeSource,new DataSourceTransactionManager(upgradeSource));assertEquals(InterviewCallLedger.Decision.BUDGET_LIMIT,reserve(ledger,"SIM_AFTER_UPGRADE",3).decision());
    }
    @Test void expiredTimeoutAllowsAnotherInterviewWithoutRefundOrResend()throws Exception{
        try(var server=new FakeAiServer()){
            server.handler=r->FakeAiServer.Reply.delayed(200,OpenAiInterviewGatewayTest.response(4).toString(),1500);
            var a=OpenAiInterviewGatewayTest.expected(true,4);var g=new OpenAiInterviewGateway(server.baseUrl(),"synthetic","gpt-6-luna",Duration.ofMillis(500),3,r->{}).withLedger(store());
            assertEquals("INTERVIEW_TIMEOUT",g.obtain(a,Duration.ofSeconds(6)).path("reason_code").asString());
            var held=db.queryForObject("select committed_usd from openai_interview_attempt where simulation_id=?",BigDecimal.class,a.simulationId());
            var b=new com.whatif.aiclient.api.ExpectedRun("SIM_B",a.aiJobId(),a.forecastOrigin(),a.dataMode(),a.modelVersion(),a.dataSnapshotId(),a.fallbackModelVersions(),a.scenario());
            assertEquals("INTERVIEW_BUSY",gateway(store(),server).obtain(b,Duration.ofSeconds(10)).path("reason_code").asString());
            db.update("update openai_interview_attempt set created_at=now()-interval '6 minutes' where simulation_id=?",a.simulationId());
            server.handler=r->FakeAiServer.Reply.json(200,OpenAiInterviewGatewayTest.response(4).toString());
            assertEquals("COMPLETED",gateway(store(),server).obtain(b,Duration.ofSeconds(10)).path("status").asString());
            assertEquals("INTERVIEW_TIMEOUT",gateway(store(),server).obtain(a,Duration.ofSeconds(10)).path("reason_code").asString());
            assertEquals(2,server.calls());assertEquals(held,db.queryForObject("select committed_usd from openai_interview_attempt where simulation_id=?",BigDecimal.class,a.simulationId()));
            assertEquals("UNCERTAIN",db.queryForObject("select state from openai_interview_attempt where simulation_id=?",String.class,a.simulationId()));
        }
    }
    @Test void staleSentKeepsBudgetAndLateAccountingSettlesExactlyOnce(){
        var old=store();reserve(old,"SIM_LATE",3);db.update("update openai_interview_attempt set created_at=now()-interval '6 minutes'");
        assertEquals(InterviewCallLedger.Decision.SEND,reserve(store(),"SIM_NEW",3).decision());
        assertEquals(InterviewCallLedger.Decision.ALREADY_SENT,reserve(store(),"SIM_LATE",3).decision());
        finish(old,"SIM_LATE");var settled=db.queryForObject("select committed_usd from openai_interview_budget",BigDecimal.class);finish(old,"SIM_LATE");
        assertEquals(settled,db.queryForObject("select committed_usd from openai_interview_budget",BigDecimal.class));assertEquals(new BigDecimal("0.01011000"),settled);
        assertEquals("COMPLETED",db.queryForObject("select state from openai_interview_attempt where simulation_id='SIM_LATE'",String.class));
    }
    @Test void staleReservationCannotResetCostOrCallLimit(){
        reserve(store(),"SIM_OLD",1);db.update("update openai_interview_attempt set created_at=now()-interval '6 minutes'");
        assertEquals(InterviewCallLedger.Decision.BUDGET_LIMIT,reserve(store(),"SIM_OTHER",1).decision());
        assertEquals(1,db.queryForObject("select used_calls from openai_interview_budget",Integer.class));assertEquals(new BigDecimal("0.01000000"),db.queryForObject("select committed_usd from openai_interview_budget",BigDecimal.class));
    }
    /* A fresh uncertain call stays quarantined across restart; expiration is tested above.
       No restart or caller-supplied flag bypasses the cooldown or refunds its unknown cost. */
    @Test void recentTimeoutQuarantinesOtherInterviewsAfterRestart()throws Exception{
        try(var server=new FakeAiServer()){
            server.handler=r->FakeAiServer.Reply.delayed(200,OpenAiInterviewGatewayTest.response(4).toString(),1500);
            var a=OpenAiInterviewGatewayTest.expected(true,4);
            var beforeRestart=new OpenAiInterviewGateway(server.baseUrl(),"synthetic-only","gpt-6-luna",Duration.ofMillis(500),3,r->{}).withLedger(store());
            assertEquals("INTERVIEW_TIMEOUT",beforeRestart.obtain(a,Duration.ofSeconds(6)).path("reason_code").asString());
            assertEquals("UNCERTAIN",db.queryForObject("select state from openai_interview_attempt where simulation_id=?",String.class,a.simulationId()));
            // "restart": brand-new gateway and ledger client, a different simulation, a now-healthy provider
            server.handler=r->FakeAiServer.Reply.json(200,OpenAiInterviewGatewayTest.response(4).toString());
            var b=new com.whatif.aiclient.api.ExpectedRun("SIM_AFTER_RESTART",a.aiJobId(),a.forecastOrigin(),a.dataMode(),a.modelVersion(),a.dataSnapshotId(),a.fallbackModelVersions(),a.scenario());
            var afterRestart=gateway(store(),server).obtain(b,Duration.ofSeconds(10));
            assertEquals("UNAVAILABLE",afterRestart.path("status").asString());
            assertEquals("INTERVIEW_BUSY",afterRestart.path("reason_code").asString());
            assertEquals(1,server.calls(),"no second paid dispatch");
            assertEquals(1,db.queryForObject("select used_calls from openai_interview_budget",Integer.class));
        }
    }
}
