package com.whatif.aiclient.http;

import com.whatif.aiclient.OfficialContractSample;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.aiclient.stub.EnvelopeAiResultValidator;
import org.junit.jupiter.api.*;
import tools.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;
import static com.whatif.aiclient.OfficialContractSample.*;

class PythonSimulateClientTest {
    FakeAiServer server;PythonSimulateClient client;
    @BeforeEach void start()throws Exception{
        server=new FakeAiServer();client=new PythonSimulateClient(new AiClientSettings(server.baseUrl(),"test-only",Duration.ofMillis(200),Duration.ofMillis(500),Duration.ofSeconds(1)),
                r->new AiDtos.ValidateResponse(true,true,expected().dataSnapshotId(),expected().modelVersion(),List.of(),List.of(),List.of(),List.of(),r.dataMode()),
                (ex,p)->{if(!new EnvelopeAiResultValidator(List.of(support())).checkSynchronous(ex,p).ok())PythonSimulateMapper.invalid();});
    }
    @AfterEach void stop(){server.close();}
    static ObjectNode response(){
        var root=OfficialContractSample.JSON.createObjectNode();root.put("ok",true);root.put("api_version","1.0");root.put("model_version","3.2");root.put("status","COMPLETED");
        var r=root.putObject("result");var p=OfficialContractSample.JSON.valueToTree(result().prediction());r.set("backend_prediction",p);r.put("forecast_origin",expected().forecastOrigin().toString());
        var plan=r.putObject("plan");plan.put("facility","SeMA_북서울미술관");plan.put("start_date",scenario().startDate().toString());plan.put("end_date",scenario().endDate().toString());
        plan.put("program_name",scenario().programName());plan.put("description",scenario().description());
        var sc=OfficialContractSample.JSON.valueToTree(scenario().toJsonTree());plan.set("days_of_week",sc.at("/operating_schedule/days_of_week"));plan.set("closed_dates",sc.at("/operating_schedule/closed_dates"));
        var sim=r.putObject("simulation");sim.put("status","COMPLETED");sim.putObject("facility").put("id","SeMA_북서울미술관");var sum=sim.putObject("summary");sum.set("baseline_visitors",p.at("/period_summary/baseline_total"));sum.set("with_program_visitors",p.at("/period_summary/with_program_total"));sum.set("delta",p.at("/comparison/absolute_change"));sum.set("delta_pct",p.at("/comparison/percent_change"));
        var weeks=sim.putArray("weekly");for(var w:p.get("weekly_predictions")){var v=weeks.addObject();v.set("baseline",w.get("baseline"));v.set("with_program",w.at("/with_program/estimate"));var days=w.at("/week/program_operating_days");v.put("days",days.size());v.set("start",days.get(0));v.set("end",days.get(days.size()-1));v.set("week",w.at("/week/window_index"));}
        return root;
    }
    @Test void transmitsOnlySupportedFieldsAndReturnsUnmodifiedPrediction(){
        server.handler=r->FakeAiServer.Reply.json(200,response().toString());
        assertEquals(result().prediction(),client.simulate(expected(),"TEST_SYNC",Duration.ofSeconds(1)));
        var request=OfficialContractSample.JSON.readTree(server.last().body());
        assertEquals("/simulate",server.last().rawPath());assertFalse(request.get("interview").asBoolean());
        assertEquals("월요일, 화요일, 수요일, 목요일, 금요일",request.get("closed").asString());
        assertFalse(request.has("operating_schedule"));assertFalse(request.has("simulation_id"));assertEquals(1,server.calls());
    }
    @TestFactory Stream<DynamicTest> rejectsMissingAndTamperedContract(){
        return Stream.of("missing","total","weekly","origin","facility","mode","special").map(name->DynamicTest.dynamicTest(name,()->{
            var r=response();switch(name){
                case "missing"->((ObjectNode)r.get("result")).remove("backend_prediction");
                case "total"->((ObjectNode)r.at("/result/backend_prediction/period_summary")).put("with_program_total",999);
                case "weekly"->((ObjectNode)r.at("/result/simulation/weekly/0")).put("baseline",999);
                case "origin"->((ObjectNode)r.get("result")).put("forecast_origin","2020-01-01");
                case "facility"->((ObjectNode)r.at("/result/plan")).put("facility","OTHER");
                case "mode"->((ObjectNode)r.at("/result/backend_prediction/target_definition")).put("unit","OTHER");
                case "special"->r.put("status","REFERENCE_ESTIMATE");
            }
            server.handler=q->FakeAiServer.Reply.json(200,r.toString());int before=server.calls();
            var fail=assertThrows(SyncFailure.class,()->client.simulate(expected(),"TEST_SYNC",Duration.ofSeconds(1)));
            assertFalse(fail.retryable());assertFalse(fail.uncertain());assertEquals(before+1,server.calls());
        }));
    }
    @TestFactory Stream<DynamicTest> httpAndJsonErrors(){return Stream.of(400,500,302,200).map(code->DynamicTest.dynamicTest("HTTP "+code,()->{
        server.handler=r->FakeAiServer.Reply.json(code,"not-json");int before=server.calls();
        var f=assertThrows(SyncFailure.class,()->client.simulate(expected(),"TEST_SYNC",Duration.ofSeconds(1)));
        assertFalse(f.retryable());assertFalse(f.uncertain());assertEquals(before+1,server.calls());
    }));}
    @Test void slowBodyHasAnAbsoluteDeadlineAndNoResend(){
        server.handler=r->new FakeAiServer.Reply(200,response().toString(),1500,true);
        var f=assertThrows(SyncFailure.class,()->client.simulate(expected(),"TEST_SYNC",Duration.ofMillis(100)));
        assertTrue(f.uncertain());assertEquals(1,server.calls());
    }
    @Test void oversizedBodyFailsClosed(){
        server.handler=r->FakeAiServer.Reply.json(200,"x".repeat(PythonSimulateClient.MAX_RESPONSE+1));
        assertThrows(SyncFailure.class,()->client.simulate(expected(),"TEST_SYNC",Duration.ofSeconds(1)));assertEquals(1,server.calls());
    }
    @Test void noFakeJobsOrSideEffectfulHealth(){
        assertThrows(UnsupportedOperationException.class,()->client.createJob(request(),"TEST_SYNC"));
        assertThrows(UnsupportedOperationException.class,()->client.health());assertEquals(0,server.calls());
    }
    @Test void connectionFailureIsUncertainAndNotRetryable()throws Exception{
        int port;try(var socket=new java.net.ServerSocket(0)){port=socket.getLocalPort();}
        var absent=new PythonSimulateClient(new AiClientSettings(java.net.URI.create("http://127.0.0.1:"+port),"test",Duration.ofMillis(100),Duration.ofMillis(300),Duration.ofSeconds(1)),
                r->new AiDtos.ValidateResponse(true,true,expected().dataSnapshotId(),expected().modelVersion(),List.of(),List.of(),List.of(),List.of(),r.dataMode()),(e,p)->{});
        var failure=assertThrows(SyncFailure.class,()->absent.simulate(expected(),"TEST",Duration.ofMillis(300)));
        assertTrue(failure.uncertain());assertFalse(failure.retryable());
    }
    @TestFactory Stream<DynamicTest> refusesUnsupportedInputsBeforeHttp(){
        return Stream.of("facility","event","attribute","text","fee","audience").map(name->DynamicTest.dynamicTest(name,()->{
            var s=scenario();var changed=new com.whatif.scenario.model.NormalizedScenario(
                    name.equals("text")?"x".repeat(1001):s.programName(),name.equals("event")?com.whatif.scenario.model.NormalizedScenario.EventType.EDUCATION:s.eventType(),s.description(),
                    name.equals("facility")?"UNKNOWN":s.facilityId(),s.startDate(),s.endDate(),s.operatingSchedule(),
                    name.equals("fee")?new com.whatif.scenario.model.NormalizedScenario.Fee(com.whatif.scenario.model.NormalizedScenario.FeeType.PARTIAL,100L,null,com.whatif.scenario.model.NormalizedScenario.FeeBasis.UNKNOWN):null,
                    s.indoorOutdoor(),name.equals("audience")?new com.whatif.scenario.model.NormalizedScenario.TargetAudience(List.of("80S"),null):null,name.equals("attribute")?List.of("unexpected"):List.of());
            assertThrows(SyncFailure.class,()->PythonSimulateMapper.request(changed));assertEquals(0,server.calls());
        }));
    }
    @TestFactory Stream<DynamicTest> rejectsDuplicateAndTrailingJson(){
        return Stream.of("{\"ok\":true,\"ok\":false}",response()+" {}").map(body->DynamicTest.dynamicTest("ambiguous JSON",()->{
            server.handler=r->FakeAiServer.Reply.json(200,body);
            assertThrows(SyncFailure.class,()->client.simulate(expected(),"TEST",Duration.ofSeconds(1)));
        }));
    }
    PythonSimulateClient compatibility(){return new PythonSimulateClient(new AiClientSettings(server.baseUrl(),"test",Duration.ofMillis(100),Duration.ofMillis(500),Duration.ofSeconds(1)),
            r->new AiDtos.ValidateResponse(true,true,expected().dataSnapshotId(),expected().modelVersion(),List.of(),List.of(),List.of(),List.of(),r.dataMode()),
            (ex,p)->com.whatif.aiclient.model.PythonSyncCompatibility.validate(ex,p,List.of(support())),true);}
    ObjectNode finalLegacy(){var r=response();((ObjectNode)r.get("result")).remove("backend_prediction");((ObjectNode)r.get("result")).remove("forecast_origin");for(var w:r.at("/result/simulation/weekly"))((ObjectNode)w).put("delta_pct",10);return r;}
    @Test void finalV32WithoutSupplementWorksOnlyAsExplicitCompatibility(){
        server.handler=r->FakeAiServer.Reply.json(200,finalLegacy().toString());var p=compatibility().simulate(expected(),"TEST",Duration.ofSeconds(1));
        assertEquals(com.whatif.aiclient.model.PythonSyncCompatibility.VERSION,p.get("transport_contract"));assertEquals(false,p.get("raw_daily_available"));
        assertNull(((java.util.Map<?,?>)p.get("provenance")).get("executed_model_version"));assertNull(p.get("prediction_interval"));
        assertThrows(SyncFailure.class,()->client.simulate(expected(),"TEST",Duration.ofSeconds(1)),"Canonical 1.4 stays strict");
    }
    @Test void neverRepairsRoundedTotalsOrDelta(){
        var r=finalLegacy();((ObjectNode)r.at("/result/simulation/summary")).put("with_program_visitors",340);
        server.handler=q->FakeAiServer.Reply.json(200,r.toString());var p=compatibility().simulate(expected(),"TEST",Duration.ofSeconds(1));
        var tree=OfficialContractSample.JSON.valueToTree(p);assertEquals(340,tree.at("/period_reported/after").asInt());assertEquals(330,tree.at("/consistency/after_weekly_sum").asInt());
        assertFalse(tree.at("/consistency/after_period_matches_weekly_sum").asBoolean());assertFalse(tree.at("/consistency/delta_matches_reported_period").asBoolean());
    }
    /* Target audience round trip. Echo shapes follow FINAL Python v3.2 parse_goal (service.py at 71c4adf): six bands, sex FEMALE/MALE,
       and a default {"ages":["20대"]} target when no goal is sent. Values are synthetic. */
    record Audience(String name,List<String> ages,String gender,String goal,String echo,boolean ok){}
    static com.whatif.aiclient.api.ExpectedRun withAudience(List<String> ages,String gender){
        var s=scenario();var e=expected();
        var changed=new com.whatif.scenario.model.NormalizedScenario(s.programName(),s.eventType(),s.description(),s.facilityId(),s.startDate(),s.endDate(),
                s.operatingSchedule(),s.fee(),s.indoorOutdoor(),new com.whatif.scenario.model.NormalizedScenario.TargetAudience(ages,gender),s.confirmedAttributes());
        return new com.whatif.aiclient.api.ExpectedRun(e.simulationId(),e.aiJobId(),e.forecastOrigin(),e.dataMode(),e.modelVersion(),e.dataSnapshotId(),e.fallbackModelVersions(),changed);
    }
    @TestFactory Stream<DynamicTest> targetAudienceUsesContractCodesAndPythonEcho(){
        var all=List.of("UNDER_10","10S","20S","30S","40S","50S","60S","70_PLUS");
        return Stream.of(
                new Audience("female",List.of("20S"),"F","20대 여성","{\"ages\":[\"20대\"],\"sex\":\"FEMALE\"}",true),
                new Audience("male",List.of("30S","40S"),"M","30대 40대 남성","{\"ages\":[\"30대\",\"40대\"],\"sex\":\"MALE\"}",true),
                new Audience("gender ALL",List.of("20S"),"ALL","20대","{\"ages\":[\"20대\"],\"sex\":null}",true),
                new Audience("gender UNSPECIFIED",List.of("20S"),"UNSPECIFIED","20대","{\"ages\":[\"20대\"],\"sex\":null}",true),
                new Audience("gender only",List.of(),"F","여성","{\"ages\":null,\"sex\":\"FEMALE\"}",true),
                new Audience("teens collapse",List.of("UNDER_10","10S"),null,"10대","{\"ages\":[\"20대 미만\"],\"sex\":null}",true),
                new Audience("seniors collapse",List.of("60S","70_PLUS"),null,"60대","{\"ages\":[\"60대 이상\"],\"sex\":null}",true),
                new Audience("all ages",all,null,"10대 20대 30대 40대 50대 60대","{\"ages\":[\"20대 미만\",\"20대\",\"30대\",\"40대\",\"50대\",\"60대 이상\"],\"sex\":null}",true),
                new Audience("nothing to send",List.of(),"ALL",null,"{\"ages\":[\"20대\"]}",true),
                new Audience("wrong sex echo",List.of("20S"),"F","20대 여성","{\"ages\":[\"20대\"],\"sex\":\"MALE\"}",false),
                new Audience("unmapped band echo",List.of("10S"),null,"10대","{\"ages\":[\"10대\"],\"sex\":null}",false),
                new Audience("dropped sex echo",List.of("20S"),"M","20대 남성","{\"ages\":[\"20대\"],\"sex\":null}",false)
        ).map(a->DynamicTest.dynamicTest(a.name(),()->{
            var r=finalLegacy();((ObjectNode)r.at("/result/plan")).set("target",OfficialContractSample.JSON.readTree(a.echo()));
            server.handler=q->FakeAiServer.Reply.json(200,r.toString());var ex=withAudience(a.ages(),a.gender());
            if(a.ok())assertEquals(com.whatif.aiclient.model.PythonSyncCompatibility.VERSION,compatibility().simulate(ex,"TEST",Duration.ofSeconds(1)).get("transport_contract"));
            else{var f=assertThrows(SyncFailure.class,()->compatibility().simulate(ex,"TEST",Duration.ofSeconds(1)));assertEquals(com.whatif.common.error.ApiErrorCode.AI_RESPONSE_INVALID,f.code());}
            var sent=OfficialContractSample.JSON.readTree(server.last().body());
            if(a.goal()==null)assertFalse(sent.has("goal"));else assertEquals(a.goal(),sent.get("goal").asString());
        }));
    }
    @TestFactory Stream<DynamicTest> unknownAudienceCodesAreRefusedBeforeHttp(){
        return Stream.of(new Audience("age",List.of("80S"),null,null,null,false),new Audience("gender",List.of("20S"),"FEMALE",null,null,false))
                .map(a->DynamicTest.dynamicTest(a.name(),()->{
                    var f=assertThrows(SyncFailure.class,()->PythonSimulateMapper.request(withAudience(a.ages(),a.gender()).scenario()));
                    assertEquals(com.whatif.common.error.ApiErrorCode.OUT_OF_SUPPORTED_RANGE,f.code());assertEquals(0,server.calls());
                }));
    }
    /* P05/P06 precheck: a refusal is reported with its contract field instead of being thrown without a cause. */
    record Refusal(String name,String code,String field,boolean facilitySupported){}
    static com.whatif.scenario.model.NormalizedScenario refused(String name){
        var s=scenario();
        return new com.whatif.scenario.model.NormalizedScenario(
                name.equals("program_name")?"x".repeat(1001):s.programName(),name.equals("event_type")?com.whatif.scenario.model.NormalizedScenario.EventType.EDUCATION:s.eventType(),
                name.equals("description")?"y".repeat(1001):s.description(),name.equals("facility_id")?"FAC_NOT_IN_PYTHON":s.facilityId(),s.startDate(),s.endDate(),s.operatingSchedule(),
                name.equals("fee")?new com.whatif.scenario.model.NormalizedScenario.Fee(com.whatif.scenario.model.NormalizedScenario.FeeType.PARTIAL,100L,null,com.whatif.scenario.model.NormalizedScenario.FeeBasis.PER_PERSON):null,
                s.indoorOutdoor(),
                name.equals("target_audience.age_groups")?new com.whatif.scenario.model.NormalizedScenario.TargetAudience(List.of("80S"),null)
                        :name.equals("target_audience.gender")?new com.whatif.scenario.model.NormalizedScenario.TargetAudience(List.of("20S"),"FEMALE"):null,
                name.equals("confirmed_attributes")?List.of("ATTR_1"):List.of());
    }
    @TestFactory Stream<DynamicTest> precheckReportsRefusalCauseWithField(){
        return Stream.of(new Refusal("facility_id","UNSUPPORTED_FACILITY","facility_id",false),
                new Refusal("event_type","OUT_OF_SUPPORTED_RANGE","event_type",true),
                new Refusal("confirmed_attributes","OUT_OF_SUPPORTED_RANGE","confirmed_attributes",true),
                new Refusal("fee","OUT_OF_SUPPORTED_RANGE","fee",true),
                new Refusal("program_name","OUT_OF_SUPPORTED_RANGE","program_name",true),
                new Refusal("description","OUT_OF_SUPPORTED_RANGE","description",true),
                new Refusal("target_audience.age_groups","OUT_OF_SUPPORTED_RANGE","target_audience.age_groups",true),
                new Refusal("target_audience.gender","OUT_OF_SUPPORTED_RANGE","target_audience.gender",true)
        ).map(c->DynamicTest.dynamicTest(c.name(),()->{
            var admissionCalls=new java.util.concurrent.atomic.AtomicInteger();
            var probe=new PythonSimulateClient(new AiClientSettings(server.baseUrl(),"test",Duration.ofMillis(100),Duration.ofMillis(500),Duration.ofSeconds(1)),
                    r->{admissionCalls.incrementAndGet();return new AiDtos.ValidateResponse(true,true,"s","m",List.of(),List.of(),List.of(),List.of(),r.dataMode());},(e,p)->{},true);
            var v=probe.validate(new AiDtos.ValidateRequest(refused(c.name()),List.of(),expected().forecastOrigin(),expected().dataMode()),"TEST");
            assertFalse(v.predictable());assertEquals(c.facilitySupported(),v.facilitySupported());assertEquals(expected().dataMode(),v.dataMode());
            assertEquals(1,v.issues().size());var issue=v.issues().getFirst();
            assertEquals(c.code(),issue.code());assertEquals(c.field(),issue.field());
            assertTrue(issue.message().matches(".*[가-힣].*"),"user-facing Korean message");assertTrue(issue.message().length()<=500);
            assertEquals(0,admissionCalls.get(),"Manifest precheck is not consulted for an input Python cannot take");assertEquals(0,server.calls());
            // Worker path keeps the exact previous behaviour: certain, non-retryable failure with the same code, no HTTP.
            var f=assertThrows(SyncFailure.class,()->probe.simulate(withRefused(c.name()),"TEST",Duration.ofSeconds(1)));
            assertEquals(c.code(),f.code().name());assertFalse(f.uncertain());assertEquals(0,server.calls());
        }));
    }
    static com.whatif.aiclient.api.ExpectedRun withRefused(String name){var e=expected();
        return new com.whatif.aiclient.api.ExpectedRun(e.simulationId(),e.aiJobId(),e.forecastOrigin(),e.dataMode(),e.modelVersion(),e.dataSnapshotId(),e.fallbackModelVersions(),refused(name));}
    @Test void supportedInputStillUsesManifestPrecheck(){
        var v=client.validate(new AiDtos.ValidateRequest(scenario(),List.of(),expected().forecastOrigin(),expected().dataMode()),"TEST");
        assertTrue(v.predictable());assertTrue(v.issues().isEmpty());assertEquals(expected().modelVersion(),v.modelVersion());assertEquals(0,server.calls());
    }
    @TestFactory Stream<DynamicTest> malformedCompatibilityDataIsRejected(){
        return Stream.of("negative","notRounded","days","dates","model","unknown").map(name->DynamicTest.dynamicTest("compat "+name,()->{
            var r=finalLegacy();switch(name){
                case "negative"->((ObjectNode)r.at("/result/simulation/summary")).put("baseline_visitors",-10);
                case "notRounded"->((ObjectNode)r.at("/result/simulation/summary")).put("with_program_visitors",331);
                case "days"->((ObjectNode)r.at("/result/simulation/weekly/0")).put("days",7);
                case "dates"->((ObjectNode)r.at("/result/simulation/weekly/0")).put("start","2020-01-01");
                case "model"->r.put("model_version","UNKNOWN");
                case "unknown"->r.put("status","SCALE_BENCHMARK");
            }
            server.handler=q->FakeAiServer.Reply.json(200,r.toString());assertThrows(SyncFailure.class,()->compatibility().simulate(expected(),"TEST",Duration.ofSeconds(1)));
        }));
    }
}
