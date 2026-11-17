package com.whatif.app.web;

import com.sun.net.httpserver.HttpServer;
import com.whatif.aiclient.OfficialContractSample;
import com.whatif.aiclient.api.AiResultValidator;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.app.WhatIfApplication;
import com.whatif.common.DataMode;
import com.whatif.simulation.validation.ForecastOriginPolicy;
import com.whatif.simulation.domain.simulation.RetryBackoff;
import com.whatif.simulation.persistence.*;
import com.whatif.simulation.worker.*;
import com.whatif.wiring.real.ManifestSample;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Real PostgreSQL + public HTTP + production REAL wiring. All AI artifacts/values are synthetic.
 * The fake's in-memory ledger survives Spring restarts only: no Python durability claim is made. */
@Tag("app-it")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PythonSyncPostgresIT {
    static final JsonMapper JSON = ManifestSample.JSON;
    @TempDir static Path temporary;
    ConfigurableApplicationContext app;
    JdbcTemplate db;
    SyntheticAi ai;
    Path manifest;
    ObjectNode metadata;
    int port;
    boolean insightsEnabled;
    String interviewUrl="";
    final HttpClient http = HttpClient.newHttpClient();
    final List<Map<String,Object>> evidence = new ArrayList<>();

    @TestConfiguration
    static class TestDate {
        @Bean @Primary ForecastOriginPolicy phase4aForecastPolicy(Environment environment) {
            var mode=DataMode.valueOf(environment.getRequiredProperty("whatif.data-mode"));
            return new ForecastOriginPolicy(mode,mode==DataMode.MOCK?LocalDate.parse("2026-10-14"):null,
                    Clock.fixed(Instant.parse("2026-11-16T03:00:00Z"),ZoneOffset.UTC));
        }
    }

    @BeforeAll void start() throws Exception {
        assertEquals("true", System.getenv("WHATIF_PHASE4A_ISOLATED"), "Explicit disposable-DB runner required");
        String url = System.getenv("WHATIF_IT_DB_URL");
        assertNotNull(url);
        assertTrue(url.matches("jdbc:postgresql://127\\.0\\.0\\.1:(?!5432/)[0-9]+/whatif_it"));
        metadata = ManifestSample.document(temporary);
        var cap = (ObjectNode) metadata.at("/facilities/0/capabilities");
        cap.put("first_date", "2026-11-23"); cap.put("last_date", "2026-12-06"); cap.put("max_forecast_days", 60);
        ManifestSample.resignMetadata(metadata);
        manifest = ManifestSample.write(temporary, metadata);
        ai = new SyntheticAi();
        boot(true);
        assertEquals("whatif_it", db.queryForObject("select current_database()", String.class));
        assertEquals(6, db.queryForObject("select count(*) from flyway_schema_history where success and version is not null", Integer.class));
    }

    void boot(boolean v14) {
        boot(v14, false);
    }
    void boot(boolean v14, boolean fixture) {
        Map<String,Object> properties = new HashMap<>();
        properties.put("spring.datasource.url", System.getenv("WHATIF_IT_DB_URL"));
        properties.put("spring.datasource.username", System.getenv("WHATIF_IT_DB_USER"));
        properties.put("spring.datasource.password", System.getenv("WHATIF_IT_DB_PASSWORD"));
        properties.put("server.address", "127.0.0.1"); properties.put("server.port", "0");
        properties.put("management.server.port", "0");
        properties.put("whatif.data-mode", "REAL"); properties.put("whatif.demo-forecast-origin", "");
        properties.put("whatif.ai.client", "python-sync"); properties.put("whatif.ai.contract", "PYTHON-SIMULATE-1.0-COMPAT");
        properties.put("whatif.ai.sync-compatibility-reviewed",true);
        properties.put("whatif.ai.python-insights-enabled",insightsEnabled);
        properties.put("whatif.ai.interview-base-url",interviewUrl);
        properties.put("whatif.ai.manifest", manifest.toString());
        properties.put("whatif.ai.base-url", ai.url());
        properties.put("whatif.ai.internal-api-key", "synthetic-local-test-only");
        properties.put("whatif.ai.connect-timeout", "300ms"); properties.put("whatif.ai.read-timeout", "1400ms");
        properties.put("whatif.worker.enabled", "false"); properties.put("whatif.worker.i03-resend-allowed", "false");
        properties.put("whatif.simulation.public-result-v14-enabled", v14);
        if (fixture) {
            properties.put("whatif.data-mode", "MOCK"); properties.put("whatif.demo-forecast-origin", "2026-10-14");
            properties.put("whatif.ai.client", "fixture"); properties.put("whatif.ai.contract", "legacy-1.3");
            properties.put("whatif.ai.manifest", "");
        }
        var environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("phase4a-isolated-test", properties));
        app = new SpringApplicationBuilder(WhatIfApplication.class,TestDate.class).environment(environment).run();
        db = app.getBean(JdbcTemplate.class);
        port = ((WebServerApplicationContext) app).getWebServer().getPort();
    }

    @BeforeEach void reset() {
        db.execute("TRUNCATE simulation_result, simulation, plan");
        ai.reset();
    }
    @AfterEach void cleanDisposableRows() {
        db.execute("TRUNCATE simulation_result, simulation, plan");
    }
    @AfterAll void stop() throws Exception {
        try {
            Path out = Path.of(System.getProperty("whatif.it.responses"), "option-b");
            Files.createDirectories(out); Files.writeString(out.resolve("evidence.json"), JSON.writeValueAsString(evidence));
        } finally {
            if (app != null) app.close();
            if (ai != null) ai.close();
        }
    }

    WorkerSettings settings= new WorkerSettings(2,Duration.ofSeconds(30),Duration.ofMillis(20),new RetryBackoff(Duration.ofMillis(20),Duration.ofMillis(50)),false);
    SimulationWorker worker(){return new SimulationWorker(new WorkerDependencies(app.getBean(SimulationRepository.class),app.getBean(PlanRepository.class),app.getBean(SimulationResultRepository.class),app.getBean(InternalAiClient.class),app.getBean(AiResultValidator.class),new TransactionTemplate(app.getBean(PlatformTransactionManager.class))),settings,Clock.systemUTC(),true,app.getBean(SyncExecutionStore.class));}
    ObjectNode input(){return (ObjectNode)JSON.readTree("""
        {"program_name":"Synthetic sync integration","event_type":"EXHIBITION","description":"Not a real prediction",
        "facility_id":"FAC_SEMA_BUKSEOUL","start_date":"2026-11-23","end_date":"2026-12-06",
        "operating_schedule":{"days_of_week":["SAT","SUN"],"start_time":"14:00","end_time":"20:00","closed_dates":[]},"confirmed_attributes":[]}
        """);}
    record Reply(int status,JsonNode body){}
    Reply http(String path,ObjectNode body,String key)throws Exception{
        var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(10));
        if(body==null)b.GET();else b.header("Content-Type","application/json").header("Idempotency-Key",key).POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        var r=http.send(b.build(),HttpResponse.BodyHandlers.ofString());return new Reply(r.statusCode(),JSON.readTree(r.body()));
    }
    String submit()throws Exception{var r=http("/api/v1/simulations",input(),"SYNC_"+UUID.randomUUID());assertEquals(202,r.status(),r.body().toString());return r.body().get("simulation_id").asString();}
    String state(String id){return db.queryForObject("select status from simulation where simulation_id=?",String.class,id);}
    String sendState(String id){return db.queryForObject("select ai_request_jsonb->'_sync'->>'state' from simulation where simulation_id=?",String.class,id);}
    void due(String id){db.update("update simulation set lease_until=null,next_attempt_at=now()-interval '1 second' where simulation_id=?",id);}
    void tick(String id){due(id);try(var w=worker()){w.runOnce();}}
    Reply status(String id)throws Exception{return http("/api/v1/simulations/"+id+"/status",null,null);}
    Reply result(String id)throws Exception{return http("/api/v1/simulations/"+id+"/result",null,null);}
    void noResult(String id){assertEquals(0,db.queryForObject("select count(*) from simulation_result where simulation_id=?",Integer.class,id));}
    void keep(String name,String id)throws Exception{evidence.add(Map.of("case",name,"simulation_id",id,"state",state(id),"send_state",sendState(id),"p07",status(id).body(),"p08_http",result(id).status(),"post_count",ai.calls.get()));}

    @Test void ordinaryRealInputContractRemainsStrict()throws Exception{
        var policy=http("/api/v1/planner/input-policy",null,null);
        assertEquals(200,policy.status());assertEquals("STANDARD_PYTHON_SYNC",policy.body().get("mode").asString());
        assertEquals(1000,policy.body().get("description_max_length").asInt());
        assertTrue(policy.body().get("description_required").asBoolean());assertTrue(policy.body().get("operating_time_required").asBoolean());
        assertEquals(200,http("/api/v1/simulations/validate",input(),"POLICY_VALID").status());
        var missingTime=input();((ObjectNode)missingTime.get("operating_schedule")).remove("start_time");((ObjectNode)missingTime.get("operating_schedule")).remove("end_time");
        for(String route:List.of("/api/v1/simulations/validate","/api/v1/simulations")){
            assertEquals(400,http(route,missingTime,"POLICY_"+UUID.randomUUID()).status());
            var missingDescription=input();missingDescription.remove("description");
            assertEquals(400,http(route,missingDescription,"POLICY_"+UUID.randomUUID()).status());
        }
        assertEquals(400,http("/api/v1/plans/structure",JSON.createObjectNode().put("program_name","이름").put("event_type","EXHIBITION"),"POLICY_STRUCTURE").status());
        var tooLong=input();tooLong.put("description","가".repeat(1001));
        assertEquals(400,http("/api/v1/simulations/validate",tooLong,"POLICY_LONG_VALIDATE").status());
        assertEquals(400,http("/api/v1/simulations",tooLong,"POLICY_LONG_CREATE").status());
        assertEquals(400,http("/api/v1/plans/structure",JSON.createObjectNode().put("program_name","이름").put("event_type","EXHIBITION").put("description","가".repeat(1001)),"POLICY_LONG_STRUCTURE").status());
    }
    @Test void p06WorkerP07P08AndNoAiJobId()throws Exception{
        String id=submit();assertEquals("QUEUED",state(id));assertEquals("NOT_SENT",sendState(id));assertEquals(0,ai.calls.get());
        assertEquals(409,result(id).status());tick(id);assertEquals("COMPLETED",state(id));assertEquals(1,ai.calls.get());
        assertNull(db.queryForObject("select ai_job_id from simulation where simulation_id=?",String.class,id));
        assertEquals(200,status(id).status());assertEquals(200,result(id).status());assertEquals(com.whatif.aiclient.model.PythonSyncCompatibility.VERSION,result(id).body().get("contract_version").asString());
        assertEquals(JSON.readTree(db.queryForObject("select public_result_jsonb::text from simulation_result where simulation_id=?",String.class,id)),result(id).body());
        keep("normal_sync_public14",id);
    }
    @Test void extensionsSurviveDbWorkerAndRuntimeSettingChange()throws Exception{
        app.close();insightsEnabled=true;boot(true);
        try{
            var b=input();b.putObject("ai_options").put("interview",true).put("n_personas",4).put("goal_visitors",30000);
            String key="EXT_"+UUID.randomUUID();var accepted=http("/api/v1/simulations",b,key);assertEquals(202,accepted.status(),accepted.body().toString());
            String id=accepted.body().get("simulation_id").asString();tick(id);assertEquals("COMPLETED",state(id));assertEquals(1,ai.calls.get());
            var saved=result(id).body();assertEquals("python-ai-insights.2",saved.at("/ai_insights/contract_version").asString());
            assertEquals("UNAVAILABLE",saved.at("/ai_insights/extensions/blocks/interview/status").asString());
            assertEquals(4,saved.at("/ai_insights/extensions/request/n_personas").asInt());
            assertFalse(saved.at("/plan/scenario").has("ai_options"));
            assertEquals(saved,JSON.readTree(db.queryForObject("select public_result_jsonb::text from simulation_result where simulation_id=?",String.class,id)));
            assertEquals(4,db.queryForObject("select (ai_request_jsonb->'simulation_request'->'ai_options'->>'n_personas')::int from simulation where simulation_id=?",Integer.class,id));
            var conflict=b.deepCopy();((ObjectNode)conflict.get("ai_options")).put("n_personas",8);assertEquals(409,http("/api/v1/simulations",conflict,key).status());
            app.close();insightsEnabled=false;boot(true);assertEquals(saved,result(id).body());
        }finally{if(insightsEnabled){app.close();insightsEnabled=false;boot(true);}}
    }
    @Test void extensionInputTypesAndRangesFailBeforeAi()throws Exception{
        app.close();insightsEnabled=true;boot(true);
        try{for(String opts:List.of("{\"interview\":true,\"n_personas\":3}","{\"interview\":true,\"n_personas\":25}","{\"interview\":true,\"n_personas\":4.5}","{\"interview\":\"true\"}","{\"goal_visitors\":0}")){
            var b=input();b.set("ai_options",JSON.readTree(opts));assertEquals(400,http("/api/v1/simulations/validate",b,"EXT_BAD_"+UUID.randomUUID()).status());
        }assertEquals(0,ai.calls.get());}finally{app.close();insightsEnabled=false;boot(true);}
    }
    @Test void allowlistedInsightsSurvivePostgresRestartAndRuntimeSettingChange()throws Exception{
        app.close();insightsEnabled=true;boot(true);
        try {
            String id=submit();tick(id);assertEquals("COMPLETED",state(id));var saved=result(id).body();
            assertEquals("1.4.0-python-sync-compat.2",saved.path("contract_version").asString());
            assertEquals("COMPLETED",saved.at("/ai_insights/blocks/explain/status").asString());
            assertFalse(saved.toString().contains("PRIVATE_SENTINEL"));assertTrue(saved.at("/prediction/prediction_interval").isNull());
            assertEquals(JSON.readTree(db.queryForObject("select public_result_jsonb::text from simulation_result where simulation_id=?",String.class,id)),saved);
            app.close();insightsEnabled=false;boot(true);assertEquals(saved,result(id).body());assertEquals(1,ai.calls.get());
            keep("insights_roundtrip_and_flag_change",id);
        } finally {if(insightsEnabled){app.close();insightsEnabled=false;boot(true);}}
    }
    @TestFactory java.util.stream.Stream<DynamicTest> unsupportedNewPublicInputsAreNotSilentlyDiscarded(){
        return java.util.stream.Stream.of("interview","n_personas","goal_visitors","family","senior","2030","fee_extension").map(k->DynamicTest.dynamicTest(k,()->{
            reset();var b=input();switch(k){
                case "interview"->b.put("interview",true);case "n_personas"->b.put("n_personas",8);case "goal_visitors"->b.put("goal_visitors",3000);
                case "fee_extension"->b.putObject("fee").put("fee_type","PAID").put("youth_fee_krw",1000);
                default->b.putObject("target_audience").putArray("age_groups").add(k);
            }
            var p05=http("/api/v1/simulations/validate",b,"NEW_"+UUID.randomUUID());
            var p06=http("/api/v1/simulations",b,"NEW_"+UUID.randomUUID());
            assertEquals(400,p05.status());assertEquals(400,p06.status());
            assertEquals(0,ai.calls.get());assertEquals(0,db.queryForObject("select count(*) from simulation",Integer.class));
        }));
    }
    @Test void duplicateP06AndConflict()throws Exception{
        String key="SYNC_"+UUID.randomUUID();var a=http("/api/v1/simulations",input(),key);var b=http("/api/v1/simulations",input(),key);
        assertEquals(202,a.status());assertEquals(a.body(),b.body());var changed=input();changed.put("program_name","Different");
        assertEquals(409,http("/api/v1/simulations",changed,key).status());String id=a.body().get("simulation_id").asString();tick(id);
        assertEquals(1,ai.calls.get());assertEquals(1,db.queryForObject("select count(*) from simulation",Integer.class));keep("idempotency",id);
    }
    /* P05/P06 tell the real cause (contract field + Korean message) of an input Python v3.2 cannot take. No AI call, no row. */
    @TestFactory java.util.stream.Stream<DynamicTest> unsupportedInputCauseReachesP05AndP06(){
        return java.util.stream.Stream.of("event_type","fee","target_audience_F_now_accepted").map(field->DynamicTest.dynamicTest(field,()->{
            reset();var body=input();
            switch(field){
                case "event_type"->body.put("event_type","EDUCATION");
                case "fee"->body.set("fee",JSON.readTree("{\"fee_type\":\"PARTIAL\",\"adult_fee_krw\":5000,\"child_fee_krw\":0,\"fee_basis\":\"PER_PERSON\"}"));
                default->body.set("target_audience",JSON.readTree("{\"age_groups\":[\"20S\"],\"gender\":\"F\"}"));
            }
            if(field.startsWith("target_audience")){   // the previously broken case is now ACCEPTED, not refused
                var p05=http("/api/v1/simulations/validate",body,"SYNC_"+UUID.randomUUID());
                assertEquals(200,p05.status(),p05.body().toString());assertTrue(p05.body().get("valid").asBoolean(),p05.body().toString());
                assertEquals(202,http("/api/v1/simulations",body,"SYNC_"+UUID.randomUUID()).status());assertEquals(0,ai.calls.get());return;
            }
            var p05=http("/api/v1/simulations/validate",body,"SYNC_"+UUID.randomUUID());
            assertEquals(200,p05.status(),p05.body().toString());assertFalse(p05.body().get("valid").asBoolean());
            assertTrue(p05.body().get("facility_supported").asBoolean());assertFalse(p05.body().get("predictable").asBoolean());
            var issue=p05.body().at("/issues/0");
            assertEquals("OUT_OF_SUPPORTED_RANGE",issue.get("code").asString());assertEquals(field,issue.get("field").asString());
            assertTrue(issue.get("message").asString().matches(".*[가-힣].*"));
            var p06=http("/api/v1/simulations",body,"SYNC_"+UUID.randomUUID());
            assertEquals(422,p06.status(),p06.body().toString());assertEquals("OUT_OF_SUPPORTED_RANGE",p06.body().at("/error/code").asString());
            assertEquals(field,p06.body().at("/error/details/issues/0/field").asString());assertEquals(issue.get("message"),p06.body().at("/error/details/issues/0/message"));
            assertEquals(0,ai.calls.get());assertEquals(0,db.queryForObject("select count(*) from simulation",Integer.class));
        }));
    }
    /* A Manifest period rejection must not be reported as an unsupported facility (A안 ManifestAiClient behaves the same). */
    @Test void manifestPeriodRejectionIsNotAFacilityRejection()throws Exception{
        var body=input();body.put("start_date","2026-12-12");body.put("end_date","2026-12-27");   // facility supported, outside capability window
        var p05=http("/api/v1/simulations/validate",body,"SYNC_"+UUID.randomUUID());
        assertEquals(200,p05.status(),p05.body().toString());assertFalse(p05.body().get("valid").asBoolean());
        assertTrue(p05.body().get("facility_supported").asBoolean(),p05.body().toString());assertFalse(p05.body().get("predictable").asBoolean());
        assertTrue(p05.body().at("/issues/0/message").asString().matches(".*[가-힣].*"));
        var p06=http("/api/v1/simulations",body,"SYNC_"+UUID.randomUUID());
        assertEquals(422,p06.status());assertNotEquals("UNSUPPORTED_FACILITY",p06.body().at("/error/code").asString(),p06.body().toString());
        assertEquals(0,ai.calls.get());assertEquals(0,db.queryForObject("select count(*) from simulation",Integer.class));
    }
    @TestFactory java.util.stream.Stream<DynamicTest> failedResponsesNeverResend(){
        return java.util.stream.Stream.of("BAD_SCHEMA","BAD_TOTAL","HTTP400","HTTP500","JSON","SPECIAL").map(mode->DynamicTest.dynamicTest(mode,()->{
            reset();ai.mode=mode;String id=submit();tick(id);tick(id);
            assertEquals("FAILED",state(id));assertEquals(1,ai.calls.get());noResult(id);assertEquals(500,result(id).status());keep(mode,id);
        }));
    }
    @Test void timeoutFencesNextJobAcrossFullApplicationRestart()throws Exception{
        String id=submit();ai.mode="SLOW";db.update("update simulation set deadline_at=now()+interval '350 milliseconds' where simulation_id=?",id);
        tick(id);assertEquals("FAILED",state(id));assertEquals("UNCERTAIN",sendState(id));assertEquals(1,ai.calls.get());
        app.close();boot(true);String next=submit();ai.mode="GOOD";tick(next);assertEquals("FAILED",state(next));assertEquals(1,ai.calls.get());noResult(next);keep("timeout_restart_endpoint_fenced",next);
    }
    @Test void lostResponseIsUncertainAndNeverResent()throws Exception{
        ai.mode="LOST";String id=submit();tick(id);tick(id);assertEquals("FAILED",state(id));assertEquals("UNCERTAIN",sendState(id));assertEquals(1,ai.calls.get());keep("lost_response",id);
    }
    @Test void roundedMismatchIsPreservedUnderSeparateContract()throws Exception{
        ai.mode="ROUNDED_MISMATCH";String id=submit();tick(id);assertEquals("COMPLETED",state(id));var p=result(id).body().get("prediction");
        assertEquals(340,p.at("/period_reported/after").asInt());assertEquals(330,p.at("/consistency/after_weekly_sum").asInt());
        assertFalse(p.at("/consistency/after_period_matches_weekly_sum").asBoolean());assertFalse(p.at("/consistency/delta_matches_reported_period").asBoolean());
        assertTrue(p.at("/prediction_interval").isNull());assertTrue(p.at("/provenance/executed_model_version").isNull());keep("rounded_mismatch_preserved_not_repaired",id);
    }
    @Test void heartbeatSurvivesMultipleLeasesAndPublishesRunning()throws Exception{
        var old=settings;settings=new WorkerSettings(1,Duration.ofMillis(180),Duration.ofMillis(20),RetryBackoff.contractDefault(),false);
        var executor=Executors.newSingleThreadExecutor();ai.mode="SLOW";String id=submit();
        try(var w=worker()){
            var running=executor.submit(w::runOnce);assertTrue(ai.entered.await(5,TimeUnit.SECONDS));
            assertEquals("RUNNING",state(id));assertEquals("PENDING",db.queryForObject("select dispatch_state from simulation where simulation_id=?",String.class,id));
            assertEquals("RUNNING",status(id).body().get("status").asString());running.get(5,TimeUnit.SECONDS);assertEquals("COMPLETED",state(id));
            assertTrue(db.queryForObject("select version from simulation where simulation_id=?",Long.class,id)>5);
        }finally{executor.shutdownNow();settings=old;}
        keep("heartbeat_multiple_leases",id);
    }
    @Test void checkpointSurvivesStoreFailureAndWorkerRestart()throws Exception{
        String id=submit();db.execute("CREATE FUNCTION sync_fail_complete() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'synthetic sync save fault'; END $$");
        db.execute("CREATE TRIGGER sync_fail_complete BEFORE UPDATE ON simulation FOR EACH ROW WHEN (NEW.status='COMPLETED') EXECUTE FUNCTION sync_fail_complete()");
        try{tick(id);noResult(id);assertEquals("RESULT_AVAILABLE",sendState(id));assertEquals(1,ai.calls.get());}
        finally{db.execute("DROP TRIGGER sync_fail_complete ON simulation");db.execute("DROP FUNCTION sync_fail_complete()");}
        app.close();boot(true);tick(id);assertEquals("COMPLETED",state(id));assertEquals(1,ai.calls.get());keep("checkpoint_store_retry_after_app_restart",id);
    }
    @Test void staleVersionLosesResultAndReplacementDoesNotRecalculate()throws Exception{
        String id=submit();ai.beforeReply=()->db.update("update simulation set version=version+1,lease_until=now()-interval '1 second' where simulation_id=?",id);
        tick(id);noResult(id);assertEquals("SENT",sendState(id));ai.beforeReply=()->{};tick(id);
        assertEquals("FAILED",state(id));assertEquals("UNCERTAIN",sendState(id));assertEquals(1,ai.calls.get());keep("lease_version_stale_no_repost",id);
    }
    @Test void twoWorkerInstancesCannotDoublePost()throws Exception{
        String id=submit();ai.mode="SLOW";var executor=Executors.newFixedThreadPool(2);
        try(var first=worker();var second=worker()){
            var a=executor.submit(first::runOnce);assertTrue(ai.entered.await(5,TimeUnit.SECONDS));var b=executor.submit(second::runOnce);
            a.get(5,TimeUnit.SECONDS);b.get(5,TimeUnit.SECONDS);assertEquals(1,ai.calls.get());assertEquals("COMPLETED",state(id));
        }finally{executor.shutdownNow();}keep("two_workers",id);
    }
    @Test void globalGatePreventsDifferentJobsRunningTogether()throws Exception{
        String a=submit(),b=submit();ai.mode="SLOW";var old=settings;settings=new WorkerSettings(1,Duration.ofSeconds(30),Duration.ofMillis(20),RetryBackoff.contractDefault(),false);
        var executor=Executors.newFixedThreadPool(2);
        try(var first=worker();var second=worker()){
            var x=executor.submit(first::runOnce);assertTrue(ai.entered.await(5,TimeUnit.SECONDS));var y=executor.submit(second::runOnce);
            x.get(5,TimeUnit.SECONDS);y.get(5,TimeUnit.SECONDS);assertEquals(1,ai.calls.get());
            ai.mode="GOOD";if(!state(a).equals("COMPLETED"))tick(a);if(!state(b).equals("COMPLETED"))tick(b);assertEquals(2,ai.calls.get());
        }finally{executor.shutdownNow();settings=old;}
    }
    @Test void completedResultRestoresWhenCreationDisabled()throws Exception{
        String id=submit();tick(id);var stored=result(id).body();app.close();boot(false);assertEquals(200,result(id).status());assertEquals(stored,result(id).body());
    }
    @Test void nonSyncRuntimeDoesNotReinterpretPendingSyncAsI03()throws Exception{
        String id=submit();app.close();boot(true,true);tick(id);assertEquals("FAILED",state(id));assertEquals(0,ai.calls.get());app.close();boot(true);
    }
    @Test void refusedConnectionIsDurablyFenced()throws Exception{
        String id=submit();ai.close();
        try{tick(id);assertEquals("FAILED",state(id));assertEquals("UNCERTAIN",sendState(id));noResult(id);}
        finally{ai=new SyntheticAi();app.close();boot(true);}
    }
    @Test void expiredLeaseAloneRejectsLateResponse()throws Exception{
        String id=submit();ai.beforeReply=()->db.update("update simulation set lease_until=now()-interval '1 second' where simulation_id=?",id);
        tick(id);noResult(id);assertEquals("SENT",sendState(id));ai.beforeReply=()->{};tick(id);
        assertEquals("UNCERTAIN",sendState(id));assertEquals(1,ai.calls.get());assertEquals("FAILED",state(id));
    }
    @Test void checkpointFailureLosesResponseSafelyWithoutRecalculation()throws Exception{
        String id=submit();db.execute("CREATE FUNCTION sync_fail_checkpoint() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'synthetic checkpoint fault'; END $$");
        db.execute("CREATE TRIGGER sync_fail_checkpoint BEFORE UPDATE ON simulation FOR EACH ROW WHEN (NEW.ai_request_jsonb->'_sync'->>'state'='RESULT_AVAILABLE') EXECUTE FUNCTION sync_fail_checkpoint()");
        try{tick(id);noResult(id);assertEquals("SENT",sendState(id));}
        finally{db.execute("DROP TRIGGER sync_fail_checkpoint ON simulation");db.execute("DROP FUNCTION sync_fail_checkpoint()");}
        app.close();boot(true);tick(id);assertEquals("FAILED",state(id));assertEquals("UNCERTAIN",sendState(id));assertEquals(1,ai.calls.get());keep("checkpoint_not_saved_no_remote_recovery",id);
    }
    @Test void changedOutputModeNeverReinterpretsPendingRequest()throws Exception{
        String id=submit();db.update("update simulation set ai_request_jsonb=jsonb_set(ai_request_jsonb,'{_sync,output_contract}','\"1.4.0\"') where simulation_id=?",id);
        tick(id);assertEquals("FAILED",state(id));assertEquals(0,ai.calls.get());
    }
    @Test void deadlineBeforeDispatchDoesNotCallPython()throws Exception{
        String id=submit();db.update("update simulation set created_at=now()-interval '5 minutes',deadline_at=now()-interval '1 second' where simulation_id=?",id);
        tick(id);assertEquals("FAILED",state(id));assertEquals(0,ai.calls.get());assertEquals("AI_TIMEOUT",db.queryForObject("select error_jsonb->>'code' from simulation where simulation_id=?",String.class,id));
    }
    @Test void storedCompatibilityCannotMasqueradeAsCanonical14()throws Exception{
        String id=submit();tick(id);db.update("update simulation_result set public_result_jsonb=jsonb_set(public_result_jsonb,'{contract_version}','\"1.4.0\"') where simulation_id=?",id);
        assertEquals(500,result(id).status());
    }
    @Test void syntheticInterviewTraversesSeparateHttpWorkerDbAndP08()throws Exception{checkSyntheticInterview("local:synthetic-test");}
    @Test void openAiShapedSyntheticInterviewPersistsWithExplicitDataBasis()throws Exception{checkSyntheticInterview("openai:gpt-6-luna");}
    void checkSyntheticInterview(String provider)throws Exception{
        try(var secondary=new SyntheticAi()){
            secondary.interviewProcess=true;secondary.interviewProvider=provider;insightsEnabled=true;interviewUrl=secondary.url();app.close();boot(true);
            var body=input();body.putObject("ai_options").put("interview",true).put("n_personas",4);
            var accepted=http("/api/v1/simulations",body,"EXT_FAKE_"+UUID.randomUUID());assertEquals(202,accepted.status());String id=accepted.body().path("simulation_id").asString();tick(id);
            assertEquals("COMPLETED",state(id));assertEquals(1,ai.calls.get());assertEquals(1,secondary.calls.get());
            var result=result(id);assertEquals(200,result.status());var iv=result.body().at("/ai_insights/extensions/blocks/interview");assertEquals("COMPLETED",iv.path("status").asString());assertEquals(4,iv.path("answers").size());
            assertEquals(provider,iv.path("provider").asString());if(provider.startsWith("openai:"))assertEquals("SYNTHETIC_PERSONAS_MINIMAL_PROGRAM",iv.path("data_basis").asString());assertFalse(iv.toString().contains("PRIVATE_SENTINEL"));
            assertEquals(result.body(),JSON.readTree(db.queryForObject("select public_result_jsonb::text from simulation_result where simulation_id=?",String.class,id)));
        }finally{interviewUrl="";insightsEnabled=false;app.close();boot(true);}
    }
    final class SyntheticAi implements AutoCloseable{
        final HttpServer server;final ExecutorService pool=Executors.newCachedThreadPool();final AtomicInteger calls=new AtomicInteger();
        volatile String mode="GOOD";volatile Runnable beforeReply=()->{};volatile CountDownLatch entered=new CountDownLatch(1);
        volatile boolean interviewProcess;
        volatile String interviewProvider="local:synthetic-test";
        SyntheticAi()throws Exception{
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);server.setExecutor(pool);server.createContext("/simulate",e->{
                try{
                    calls.incrementAndGet();var request=JSON.readTree(e.getRequestBody().readAllBytes());assertEquals(interviewProcess,request.get("interview").asBoolean());entered.countDown();
                    if(mode.equals("LOST")){e.close();return;}
                    if(mode.equals("SLOW"))Thread.sleep(650);
                    var response=response(request);int code=mode.equals("HTTP400")?400:mode.equals("HTTP500")?500:200;
                    if(interviewProcess){var iv=((ObjectNode)response.get("result")).putObject("interview");iv.put("status","COMPLETED").put("meaningful",true).put("provider",interviewProvider).put("n_personas",4);if(interviewProvider.startsWith("openai:"))iv.put("data_basis","SYNTHETIC_PERSONAS_MINIMAL_PROGRAM");iv.putObject("summary").put("interest_mean",3);var rows=iv.putArray("answers");for(int i=0;i<4;i++)rows.addObject().put("interest",3).put("intent","잘 모르겠다").put("comment","합성 계약 시험 응답입니다").put("id","PRIVATE_SENTINEL");}
                    // FINAL v3.2 response shape: absolutely no requested AI output supplement.
                    ((ObjectNode)response.get("result")).remove("backend_prediction");((ObjectNode)response.get("result")).remove("forecast_origin");
                    if(mode.equals("BAD_SCHEMA"))((ObjectNode)response.at("/result/simulation")).remove("summary");
                    if(mode.equals("BAD_TOTAL"))((ObjectNode)response.at("/result/simulation/summary")).put("baseline_visitors",-10);
                    if(mode.equals("ROUNDED_MISMATCH"))((ObjectNode)response.at("/result/simulation/summary")).put("with_program_visitors",340);
                    if(mode.equals("SPECIAL"))response.put("status","REFERENCE_ESTIMATE");
                    beforeReply.run();byte[] bytes=(mode.equals("JSON")?"not-json":response.toString()).getBytes(StandardCharsets.UTF_8);
                    e.getResponseHeaders().set("Content-Type","application/json");e.sendResponseHeaders(code,bytes.length);e.getResponseBody().write(bytes);
                }catch(InterruptedException interrupted){Thread.currentThread().interrupt();}catch(java.io.IOException ignored){}finally{e.close();}
            });server.start();
        }
        String url(){return "http://127.0.0.1:"+server.getAddress().getPort();}
        void reset(){mode="GOOD";calls.set(0);beforeReply=()->{};entered=new CountDownLatch(1);}
        ObjectNode response(JsonNode request){
            String sample=OfficialContractSample.JSON.writeValueAsString(OfficialContractSample.result());
            for(int day=29;day>=16;day--){String d="2026-11-"+day;sample=sample.replace(d,"SHIFT_"+LocalDate.parse(d).plusDays(7));}sample=sample.replace("SHIFT_","");
            var prediction=(ObjectNode)JSON.readTree(sample).get("prediction");prediction.set("model_version",metadata.get("model_version"));prediction.set("executed_model_version",metadata.get("model_version"));prediction.set("data_snapshot_id",metadata.get("data_snapshot_id"));
            var cutoffs=metadata.get("source_cutoffs").deepCopy();for(var c:cutoffs)((ObjectNode)c).putNull("reason_code");prediction.set("source_cutoffs",cutoffs);
            for(var v:prediction.get("scenario_runs")){var r=(ObjectNode)v;r.set("model_version",metadata.get("model_version"));r.set("data_snapshot_id",metadata.get("data_snapshot_id"));r.set("feature_set_version",metadata.get("feature_set_version"));r.put("forecast_origin","2026-11-16");}
            var root=JSON.createObjectNode();root.put("ok",true);root.put("api_version","1.0");root.put("model_version","3.2");root.put("status","COMPLETED");
            var r=root.putObject("result");r.set("backend_prediction",prediction);r.put("forecast_origin","2026-11-16");
            var plan=r.putObject("plan");plan.put("facility","SeMA_북서울미술관");plan.put("start_date","2026-11-23");plan.put("end_date","2026-12-06");plan.putArray("days_of_week").add("SAT").add("SUN");plan.putArray("closed_dates");
            plan.set("program_name",request.get("program_name"));plan.set("description",request.get("description"));
            var sim=r.putObject("simulation");sim.put("status","COMPLETED");sim.putObject("facility").put("id","SeMA_북서울미술관");var sum=sim.putObject("summary");sum.set("baseline_visitors",prediction.at("/period_summary/baseline_total"));sum.set("with_program_visitors",prediction.at("/period_summary/with_program_total"));sum.set("delta",prediction.at("/comparison/absolute_change"));sum.set("delta_pct",prediction.at("/comparison/percent_change"));
            var weeks=sim.putArray("weekly");for(var v:prediction.get("weekly_predictions")){var w=weeks.addObject();w.set("baseline",v.get("baseline"));w.set("with_program",v.at("/with_program/estimate"));w.set("delta_pct",v.at("/comparison/percent_change"));var days=v.at("/week/program_operating_days");w.put("days",days.size());w.set("start",days.get(0));w.set("end",days.get(days.size()-1));w.set("week",v.at("/week/window_index"));}
            var ex=r.putObject("explain");ex.put("status","COMPLETED");ex.put("baseline",300);ex.put("with_program",330);ex.putArray("drivers");ex.put("model_path","PRIVATE_SENTINEL");
            r.putObject("segments").put("lg_share","PRIVATE_SENTINEL");
            return root;
        }
        public void close(){server.stop(0);pool.shutdownNow();}
    }
}
