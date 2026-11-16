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
class Public14PostgresIT {
    static final JsonMapper JSON = ManifestSample.JSON;
    @TempDir static Path temporary;
    ConfigurableApplicationContext app;
    JdbcTemplate db;
    SyntheticAi ai;
    Path manifest;
    ObjectNode metadata;
    int port;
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
        assertEquals(5, db.queryForObject("select count(*) from flyway_schema_history where success and version is not null", Integer.class));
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
        properties.put("whatif.ai.client", "http"); properties.put("whatif.ai.contract", "BAI-1.1.0");
        properties.put("whatif.ai.manifest", manifest.toString());
        properties.put("whatif.ai.base-url", ai.url());
        properties.put("whatif.ai.internal-api-key", "synthetic-local-test-only");
        properties.put("whatif.ai.connect-timeout", "300ms"); properties.put("whatif.ai.read-timeout", "500ms");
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
            Path out = Path.of(System.getProperty("whatif.it.responses"), "phase4a");
            Files.createDirectories(out); Files.writeString(out.resolve("evidence.json"), JSON.writeValueAsString(evidence));
        } finally {
            if (app != null) app.close();
            if (ai != null) ai.close();
        }
    }

    SimulationWorker worker() {
        return new SimulationWorker(new WorkerDependencies(app.getBean(SimulationRepository.class),
                app.getBean(PlanRepository.class), app.getBean(SimulationResultRepository.class),
                app.getBean(InternalAiClient.class), app.getBean(AiResultValidator.class),
                new TransactionTemplate(app.getBean(PlatformTransactionManager.class))),
                new WorkerSettings(2, Duration.ofSeconds(30), Duration.ofMillis(20),
                        new RetryBackoff(Duration.ofMillis(20), Duration.ofMillis(50)), false), Clock.systemUTC(), true);
    }
    ObjectNode input() {
        return (ObjectNode) JSON.readTree("""
            {"program_name":"Synthetic integration test","event_type":"EXHIBITION","description":"Not an actual AI prediction",
             "facility_id":"FAC_SEMA_BUKSEOUL","start_date":"2026-11-23","end_date":"2026-12-06",
             "operating_schedule":{"days_of_week":["SAT","SUN"],"start_time":"14:00","end_time":"20:00","closed_dates":[]},
             "confirmed_attributes":[]}
            """);
    }
    record Reply(int status, JsonNode body) { }
    Reply request(String method, String path, ObjectNode body, String key) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(10));
        if (body == null) builder.GET();
        else builder.header("Content-Type", "application/json").header("Idempotency-Key", key)
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), JSON.readTree(response.body()));
    }
    String submit() throws Exception {
        var reply = request("POST", "/api/v1/simulations", input(), "PHASE4A_" + UUID.randomUUID());
        assertEquals(202, reply.status(), reply.body().toString());
        return reply.body().get("simulation_id").asString();
    }
    Reply status(String id) throws Exception { return request("GET", "/api/v1/simulations/" + id + "/status", null, null); }
    Reply result(String id) throws Exception { return request("GET", "/api/v1/simulations/" + id + "/result", null, null); }
    String state(String id) { return db.queryForObject("select status from simulation where simulation_id=?", String.class, id); }
    String job(String id) { return db.queryForObject("select ai_job_id from simulation where simulation_id=?", String.class, id); }
    void due(String id) { db.update("update simulation set next_attempt_at=now()-interval '1 second', lease_until=null where simulation_id=?", id); }
    void tick(SimulationWorker worker, String id) { due(id); worker.runOnce(); }
    void dispatch(SimulationWorker worker, String id) { tick(worker,id); assertNotNull(job(id)); }
    void complete(SimulationWorker worker, String id) { dispatch(worker,id); ai.mode="COMPLETED"; tick(worker,id); assertEquals("COMPLETED",state(id)); }
    void noResult(String id) { assertEquals(0,db.queryForObject("select count(*) from simulation_result where simulation_id=?",Integer.class,id)); }
    String error(String id) { return db.queryForObject("select error_jsonb->>'code' from simulation where simulation_id=?", String.class,id); }
    void record(String test, String id) throws Exception {
        assertEquals(200,status(id).status());
        assertEquals(state(id),status(id).body().get("status").asString());
        evidence.add(Map.of("case",test,"simulation_id",id,"p07_http",status(id).status(),"p07",status(id).body(),
                "p08_http",result(id).status(),"p08",result(id).body(),"i03_calls",ai.creates.get(),"i04_calls",ai.polls.get(),"i05_calls",ai.results.get()));
    }

    @Test void normalFlowAndExactJsonbRestoration() throws Exception {
        String id=submit(); assertEquals("QUEUED",state(id)); assertNull(job(id)); assertEquals(409,result(id).status());
        assertEquals(200,status(id).status());assertEquals("QUEUED",status(id).body().get("status").asString());
        try(var w=worker()) {
            dispatch(w,id); ai.mode="QUEUED"; tick(w,id); assertEquals("QUEUED",state(id));
            ai.mode="RUNNING"; tick(w,id); assertEquals("RUNNING",state(id));
            assertEquals(200,status(id).status());assertEquals("RUNNING",status(id).body().get("status").asString());
            ai.mode="COMPLETED"; tick(w,id); assertEquals("COMPLETED",state(id));
        }
        var reply=result(id); assertEquals(200,reply.status()); var body=reply.body();
        assertEquals("1.4.0",body.get("contract_version").asString());
        assertEquals("OFFICIAL_ATTENDANCE",body.at("/target_definition/target").asString());
        assertEquals("PERSONS",body.at("/target_definition/unit").asString());
        assertEquals("2026-11-23",body.at("/weekly_predictions/0/week/start_date").asString());
        assertEquals("2026-11-30",body.at("/weekly_predictions/1/week/start_date").asString());
        assertEquals(300,body.at("/period_summary/baseline_total").asInt());
        assertEquals(330,body.at("/period_summary/with_program_total").asInt());
        assertTrue(body.at("/period_summary/lower").isNull());
        assertEquals("INTERVAL_NOT_VALIDATED_FOR_SCHEDULE",body.at("/period_summary/interval_reason_code").asString());
        assertFalse(body.at("/comparison/is_causal_effect").asBoolean());
        assertEquals(JSON.readTree(db.queryForObject("select public_result_jsonb::text from simulation_result where simulation_id=?",String.class,id)),body);
        assertEquals(1,ai.creates.get()); assertEquals(3,ai.polls.get()); assertEquals(1,ai.results.get());
        record("normal_QUEUED_RUNNING_COMPLETED_JSONB",id);
    }

    @Test void idempotencyAndPayloadConflict() throws Exception {
        String key="PHASE4A_"+UUID.randomUUID();
        var a=request("POST","/api/v1/simulations",input(),key); var b=request("POST","/api/v1/simulations",input(),key);
        assertEquals(202,a.status()); assertEquals(202,b.status()); assertEquals(a.body(),b.body());
        var changed=input(); changed.put("program_name","Different request");
        assertEquals(409,request("POST","/api/v1/simulations",changed,key).status());
        assertEquals(1,db.queryForObject("select count(*) from simulation",Integer.class));
        String id=a.body().get("simulation_id").asString(); try(var w=worker()){complete(w,id);}
        record("duplicate_and_conflict",id);
    }

    @Test void transientPollFailureRetriesSameJob() throws Exception {
        String id=submit(); try(var w=worker()) {
            dispatch(w,id); String accepted=job(id); ai.mode="UNAVAILABLE"; tick(w,id);
            assertNotEquals("FAILED",state(id)); assertEquals(1,db.queryForObject("select attempts from simulation where simulation_id=?",Integer.class,id));
            assertEquals(accepted,job(id)); ai.mode="COMPLETED"; tick(w,id); assertEquals("COMPLETED",state(id));
        } assertEquals(1,ai.creates.get()); record("transient_I04_recovery",id);
    }

    @Test void permanentPollFailureDoesNotRetry() throws Exception {
        String id=submit(); try(var w=worker()){dispatch(w,id); ai.mode="PERMANENT";tick(w,id);tick(w,id);}
        assertEquals("FAILED",state(id)); assertEquals(1,ai.polls.get()); noResult(id); record("permanent_error",id);
    }
    @Test void missingAiJobDoesNotResubmit() throws Exception {
        String id=submit();try(var w=worker()){dispatch(w,id);ai.mode="MISSING";tick(w,id);tick(w,id);}
        assertEquals("FAILED",state(id));assertEquals(1,ai.creates.get());noResult(id);record("missing_job_no_resubmit",id);
    }
    @Test void invalidWeeklyTotalIsRejected() throws Exception {
        String id=submit();try(var w=worker()){dispatch(w,id);ai.mode="BAD_TOTAL";tick(w,id);}
        assertEquals("FAILED",state(id));assertEquals("AI_RESPONSE_INVALID",error(id));noResult(id);record("bad_weekly_sum",id);
    }
    @Test void unvalidatedIntervalIsRejectedRatherThanInvented() throws Exception {
        String id=submit();try(var w=worker()){dispatch(w,id);ai.mode="BAD_INTERVAL";tick(w,id);}
        assertEquals("FAILED",state(id));assertEquals("AI_RESPONSE_INVALID",error(id));noResult(id);record("unvalidated_interval",id);
    }
    @Test void readTimeoutCanRetryPollingButDeadlineStopsIt() throws Exception {
        String id=submit();try(var w=worker()){dispatch(w,id);ai.mode="TIMEOUT";tick(w,id);
            assertNotEquals("FAILED",state(id)); assertEquals(1,ai.creates.get());
            db.update("update simulation set created_at=now()-interval '5 minutes', deadline_at=now()-interval '1 second' where simulation_id=?",id);
            tick(w,id);assertEquals("FAILED",state(id));assertEquals("AI_TIMEOUT",error(id));}
        noResult(id);record("poll_timeout_deadline",id);
    }
    @Test void lostI03ResponseNeverAutomaticallyResends() throws Exception {
        String id=submit();ai.mode="LOST_ACCEPT";try(var w=worker()){tick(w,id);assertNull(job(id));tick(w,id);tick(w,id);
            assertEquals(1,ai.creates.get()); assertEquals(1,ai.jobs.size());
            tick(w,id);}
        assertEquals("FAILED",state(id));assertEquals("AI_TIMEOUT",error(id));noResult(id);record("lost_accept_no_I03_resend",id);
    }
    @Test void applicationRestartRecoversAcceptedJobAndKeepsStoredVersionWhenDisabled() throws Exception {
        String id=submit();try(var w=worker()){dispatch(w,id);ai.mode="RUNNING";tick(w,id);}
        String accepted=job(id);app.close();boot(true);
        assertEquals(accepted,job(id));ai.mode="COMPLETED";try(var w=worker()){tick(w,id);}
        assertEquals("COMPLETED",state(id));assertEquals(1,ai.creates.get());JsonNode stored=result(id).body();
        app.close();boot(false);assertEquals(stored,result(id).body());assertEquals(200,result(id).status());
        record("full_app_restart_and_v14_creation_flag_off_read",id);
    }
    @Test void transactionFailureRollsBackResultInsertAndRetriesSameJob() throws Exception {
        String id=submit();try(var w=worker()){dispatch(w,id);ai.mode="COMPLETED";
            db.execute("CREATE FUNCTION phase4a_fail_complete() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'synthetic transaction fault'; END $$");
            db.execute("CREATE TRIGGER phase4a_fail_complete BEFORE UPDATE ON simulation FOR EACH ROW WHEN (NEW.status='COMPLETED') EXECUTE FUNCTION phase4a_fail_complete()");
            try{tick(w,id);noResult(id);assertNotEquals("COMPLETED",state(id));}
            finally{db.execute("DROP TRIGGER phase4a_fail_complete ON simulation");db.execute("DROP FUNCTION phase4a_fail_complete()");}
            tick(w,id);assertEquals("COMPLETED",state(id));}
        assertEquals(1,ai.creates.get());assertEquals(2,ai.results.get());record("transaction_rollback_and_retry",id);
    }
    @Test void unsupportedFacilityIsRejectedBeforeJobCreation() throws Exception {
        var request=input();request.put("facility_id","FAC_SEMA_PHOTO");
        var reply=request("POST","/api/v1/simulations",request,"PHASE4A_"+UUID.randomUUID());
        assertEquals(422,reply.status());assertEquals(0,db.queryForObject("select count(*) from simulation",Integer.class));assertEquals(0,ai.creates.get());
    }
    @Test void unknownPersistedVersionIsBlockedWithoutRewritingJson() throws Exception {
        String id=submit();try(var w=worker()){complete(w,id);}
        db.update("update simulation_result set public_result_jsonb=jsonb_set(public_result_jsonb,'{contract_version}','\"9.9.9\"') where simulation_id=?",id);
        var reply=result(id);assertEquals(500,reply.status());assertEquals("INTERNAL_ERROR",reply.body().at("/error/code").asString());
        assertEquals("9.9.9",db.queryForObject("select public_result_jsonb->>'contract_version' from simulation_result where simulation_id=?",String.class,id));
        record("unknown_version_blocked_not_rewritten",id);
    }
    @Test void staleWorkerVersionCannotSavePublic14AndNewWorkerResumes() throws Exception {
        String id=submit();try(var first=worker()) {
            dispatch(first,id);ai.mode="COMPLETED";
            ai.beforeResult=()->db.update("update simulation set version=version+1, lease_until=now()-interval '1 second' where simulation_id=?",id);
            try{tick(first,id);noResult(id);assertNotEquals("COMPLETED",state(id));}
            finally{ai.beforeResult=()->{};}
        }
        try(var replacement=worker()){tick(replacement,id);}
        assertEquals("COMPLETED",state(id));assertEquals(1,ai.creates.get());assertEquals(2,ai.results.get());
        assertEquals(1,db.queryForObject("select count(*) from simulation_result where simulation_id=?",Integer.class,id));
        record("stale_version_rolls_back_and_new_worker_recovers",id);
    }
    @Test void fixtureStaysMockPublic13EvenWith14CreationEnabledAndRestoresUnderRealRuntime() throws Exception {
        app.close();boot(true,true);
        try {
            var request=(ObjectNode)JSON.readTree(Files.readString(Path.of(System.getProperty("contract.examples"),"06_simulation_request.json")));
            var accepted=request("POST","/api/v1/simulations",request,"PHASE4A_"+UUID.randomUUID());
            assertEquals(202,accepted.status(),accepted.body().toString());String id=accepted.body().get("simulation_id").asString();
            try(var w=worker()){tick(w,id);tick(w,id);}
            var stored=result(id);assertEquals(200,stored.status());assertEquals("1.3.0",stored.body().get("contract_version").asString());
            assertEquals("MOCK",stored.body().get("data_mode").asString());
            app.close();boot(false);assertEquals(stored.body(),result(id).body());
            record("fixture_13_remains_mock_and_restores_under_real_runtime",id);
            db.update("update simulation_result set public_result_jsonb=jsonb_set(public_result_jsonb,'{data_mode}','\"REAL\"') where simulation_id=?",id);
            assertEquals(500,result(id).status(),"Changing a stored MOCK result into REAL is rejected");
        } finally {app.close();boot(true);}
    }

    final class SyntheticAi implements AutoCloseable {
        final HttpServer server;
        final ExecutorService executor=Executors.newCachedThreadPool();
        final Map<String,ObjectNode> jobs=new ConcurrentHashMap<>();
        final AtomicInteger creates=new AtomicInteger(), polls=new AtomicInteger(), results=new AtomicInteger();
        volatile String mode="QUEUED";
        volatile Runnable beforeResult=()->{};
        SyntheticAi() throws Exception {
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);server.setExecutor(executor);
            server.createContext("/",exchange->{
                try{
                    String path=exchange.getRequestURI().getPath(); ObjectNode request=null; ObjectNode response; int code=200; long delay=0;
                    if(exchange.getRequestMethod().equals("POST"))request=(ObjectNode)JSON.readTree(exchange.getRequestBody().readAllBytes());
                    if(path.endsWith("/validate")) {
                        response=JSON.createObjectNode();response.put("facility_supported",true);response.put("predictable",true);
                        response.put("data_snapshot_id",metadata.get("data_snapshot_id").asString());response.put("model_version",metadata.get("model_version").asString());
                        response.putArray("fallback_model_versions");response.set("inputs",JSON.valueToTree(OfficialContractSample.result().prediction().get("input_application")));
                        response.putArray("warnings");response.putArray("issues");response.put("data_mode","REAL");
                    } else if(exchange.getRequestMethod().equals("POST") && path.endsWith("/simulation-jobs")) {
                        creates.incrementAndGet();String id=request.get("simulation_id").asString();jobs.putIfAbsent(id,request);
                        response=JSON.createObjectNode();response.put("ai_job_id","AI_"+id);response.put("simulation_id",id);response.put("status","ACCEPTED");
                        response.set("data_snapshot_id",request.get("data_snapshot_id"));response.set("model_version",request.get("model_version"));response.put("data_mode","REAL");code=202;
                        if(mode.equals("LOST_ACCEPT"))delay=1200;
                    } else {
                        String[] parts=path.split("/");boolean isResult=path.endsWith("/result");
                        String aiId=parts[parts.length-2];String id=aiId.substring(3);request=jobs.get(id);
                        if(isResult){results.incrementAndGet();response=prediction(request,aiId);beforeResult.run();}
                        else {
                            polls.incrementAndGet();
                            response=JSON.createObjectNode();response.put("ai_job_id",aiId);response.put("simulation_id",id);
                            String status=Set.of("QUEUED","RUNNING").contains(mode)?mode:"COMPLETED";
                            response.put("status",status);response.put("progress",status.equals("COMPLETED")?100:30);response.putArray("steps").addObject().put("code","PREDICT").put("status",status.equals("COMPLETED")?"COMPLETED":"RUNNING");response.putNull("error");
                            if(mode.equals("UNAVAILABLE")){code=503;response=errorBody("AI_UNAVAILABLE");}
                            if(mode.equals("PERMANENT")){code=500;response=errorBody("MODEL_OUTPUT_INVALID");}
                            if(mode.equals("MISSING")){code=404;response=errorBody("AI_JOB_NOT_FOUND");}
                            if(mode.equals("TIMEOUT"))delay=1200;
                        }
                    }
                    if(delay>0)Thread.sleep(delay);
                    byte[] bytes=JSON.writeValueAsString(response).getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type","application/json");exchange.sendResponseHeaders(code,bytes.length);exchange.getResponseBody().write(bytes);
                }catch(InterruptedException e){Thread.currentThread().interrupt();}catch(java.io.IOException ignored){}finally{exchange.close();}
            });server.start();
        }
        String url(){return "http://127.0.0.1:"+server.getAddress().getPort();}
        void reset(){mode="QUEUED";beforeResult=()->{};jobs.clear();creates.set(0);polls.set(0);results.set(0);}
        ObjectNode errorBody(String code){var r=JSON.createObjectNode();var e=r.putObject("error");e.put("code",code);e.put("message","Synthetic test fault");e.putNull("field");e.putObject("details");e.put("request_id","PHASE4A_SYNTHETIC");return r;}
        ObjectNode prediction(ObjectNode request,String aiId){
            // Shift the published synthetic sample by one week, then pin every manifest identity.
            String sample=OfficialContractSample.JSON.writeValueAsString(OfficialContractSample.result());
            for(int day=29;day>=16;day--){String before="2026-11-"+day;String after=LocalDate.parse(before).plusDays(7).toString();sample=sample.replace(before,"SHIFT_"+after);}
            sample=sample.replace("SHIFT_","");
            var root=(ObjectNode)JSON.readTree(sample);root.put("simulation_id",request.get("simulation_id").asString());root.put("ai_job_id",aiId);root.set("forecast_origin",request.get("forecast_origin"));
            var p=(ObjectNode)root.get("prediction");p.set("data_snapshot_id",metadata.get("data_snapshot_id"));p.set("model_version",metadata.get("model_version"));p.set("executed_model_version",metadata.get("model_version"));
            var cutoffs=metadata.get("source_cutoffs").deepCopy();for(var cutoff:cutoffs)((ObjectNode)cutoff).putNull("reason_code");p.set("source_cutoffs",cutoffs);
            for(var run:p.get("scenario_runs")){var r=(ObjectNode)run;r.set("model_version",metadata.get("model_version"));r.set("data_snapshot_id",metadata.get("data_snapshot_id"));r.set("feature_set_version",metadata.get("feature_set_version"));r.set("forecast_origin",request.get("forecast_origin"));}
            if(mode.equals("BAD_TOTAL"))((ObjectNode)p.get("period_summary")).put("with_program_total",999);
            if(mode.equals("BAD_INTERVAL")){var s=(ObjectNode)p.get("period_summary");s.put("lower",300);s.put("upper",360);s.putNull("interval_reason_code");}
            return root;
        }
        public void close(){server.stop(0);executor.shutdownNow();}
    }
}
