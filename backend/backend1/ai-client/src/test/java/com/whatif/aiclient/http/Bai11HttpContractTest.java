package com.whatif.aiclient.http;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.aiclient.stub.EnvelopeAiResultValidator;
import com.whatif.common.error.ApiErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import static com.whatif.aiclient.OfficialContractSample.*;
import static org.junit.jupiter.api.Assertions.*;

class Bai11HttpContractTest {
    FakeAiServer server;
    HttpInternalAiClient client;
    static final String RID = "req_contract_test";
    @BeforeEach void start() throws IOException {
        server = new FakeAiServer();
        client = HttpInternalAiClient.bai11(new AiClientSettings(server.baseUrl(), "test-only-key",
                Duration.ofSeconds(1), Duration.ofMillis(500), Duration.ofSeconds(2)));
    }
    @AfterEach void stop() { server.close(); }
    String accepted() { var ex=expected(); return AiJson.MAPPER.writeValueAsString(new AiDtos.JobAccepted(ex.aiJobId(),ex.simulationId(),"ACCEPTED",ex.dataSnapshotId(),ex.modelVersion(),ex.dataMode())); }
    String error(String code) { return "{\"error\":{\"code\":\""+code+"\",\"message\":\"contract test\",\"field\":null,\"details\":{},\"request_id\":\""+RID+"\"}}"; }

    @Test void preservesStructuredInputAndPinsAcceptance() {
        server.handler=r -> FakeAiServer.Reply.json(202,accepted());
        assertEquals(expected().aiJobId(),client.createJob(request(),RID).aiJobId());
        var recorded=server.last(); var body=AiJson.MAPPER.readTree(recorded.body());
        assertEquals("POST",recorded.method()); assertEquals("/internal/ai/v1/simulation-jobs",recorded.rawPath());
        assertEquals(AiJson.MAPPER.valueToTree(scenario().toJsonTree()),body.get("simulation_request"));
        assertEquals("14:00",body.at("/simulation_request/operating_schedule/start_time").asString());
        assertEquals("FAC_SEMA_BUKSEOUL",body.at("/simulation_request/facility_id").asString());
        assertFalse(body.get("simulation_request").has("facility_name"),"Exact catalog ID; no fuzzy name conversion");
        assertEquals(RID,recorded.headers().getFirst("X-Request-Id"));
    }
    @Test void mockServerReusesIdentityForSameRequest() {
        var ledger=new ConcurrentHashMap<String,String>();
        server.handler=r -> {
            String previous=ledger.putIfAbsent(request().simulationId(),r.body());
            return FakeAiServer.Reply.json(previous==null||previous.equals(r.body())?202:409,
                    previous==null||previous.equals(r.body())?accepted():error("IDEMPOTENCY_CONFLICT"));
        };
        assertEquals(client.createJob(request(),RID),client.createJob(request(),RID));
        var r=request(); var sc=scenario();
        var changed=new com.whatif.scenario.model.NormalizedScenario("다른 전시",sc.eventType(),sc.description(),sc.facilityId(),sc.startDate(),sc.endDate(),sc.operatingSchedule(),sc.fee(),sc.indoorOutdoor(),sc.targetAudience(),sc.confirmedAttributes());
        var conflict=new AiDtos.JobRequest(r.simulationId(),r.forecastOrigin(),r.dataSnapshotId(),r.modelVersion(),r.dataMode(),changed,r.confirmedAttributes());
        var e=assertThrows(AiClientException.class,()->client.createJob(conflict,RID));
        assertEquals(ApiErrorCode.IDEMPOTENCY_CONFLICT,e.code()); assertFalse(e.retryable());
        assertEquals(1,ledger.size()); // Fake behavior only, not Python persistence evidence.
    }
    @TestFactory Stream<DynamicTest> statusAndResultTransport() {
        return Stream.of("QUEUED","RUNNING","COMPLETED").map(status -> DynamicTest.dynamicTest(status,()->{
            server.handler=r -> r.rawPath().endsWith("/result")
                ? FakeAiServer.Reply.json(200,AiJson.MAPPER.writeValueAsString(result()))
                : FakeAiServer.Reply.json(200,AiJson.MAPPER.writeValueAsString(new AiDtos.JobStatus(expected().aiJobId(),expected().simulationId(),status,"COMPLETED".equals(status)?100:40,List.of(new AiDtos.Step("PREDICT","COMPLETED".equals(status)?"COMPLETED":"RUNNING")),null)));
            assertEquals(status,client.getJobStatus(expected().aiJobId(),RID).status());
            if("COMPLETED".equals(status)) {
                var check=new EnvelopeAiResultValidator(List.of(support())).check(expected(),client.getJobResult(expected().aiJobId(),RID));
                assertTrue(check.ok(),check.violations().toString());
            }
        }));
    }
    @TestFactory Stream<DynamicTest> distinguishesPermanentAndTransientErrors() {
        record Case(int http,String code,boolean retry) { }
        return Stream.of(new Case(429,"AI_BUSY",true),new Case(502,"AI_UNAVAILABLE",true),new Case(503,"AI_UNAVAILABLE",true),
                new Case(504,"AI_UNAVAILABLE",true),new Case(500,"MODEL_OUTPUT_INVALID",false),new Case(400,"BAD_REQUEST",false),
                new Case(401,"UNAUTHORIZED",false),new Case(403,"FORBIDDEN",false),new Case(409,"IDEMPOTENCY_CONFLICT",false),
                new Case(422,"OUT_OF_SUPPORTED_RANGE",false)).map(c -> DynamicTest.dynamicTest(c.http()+" "+c.code(),()->{
            server.handler=r -> FakeAiServer.Reply.json(c.http(),error(c.code()));
            int before=server.calls(); var e=assertThrows(AiClientException.class,()->client.createJob(request(),RID));
            assertEquals(c.retry(),e.retryable()); assertEquals(before+1,server.calls(),"No automatic HTTP resend");
        }));
    }
    @Test void lostResponseIsNotAutomaticallyResent() {
        server.handler=r -> FakeAiServer.Reply.delayed(202,accepted(),1500);
        var e=assertThrows(AiClientException.class,()->client.createJob(request(),RID));
        assertEquals(ApiErrorCode.AI_TIMEOUT,e.code()); assertTrue(e.retryable());
        assertEquals(1,server.calls(),"Eligible only; Worker default resend gate remains false");
    }
    @TestFactory Stream<DynamicTest> pollingAndResultClassifyBusyAndCalculationFailure() {
        return Stream.of("I04", "I05").flatMap(operation -> Stream.of(429,500,503).map(status ->
            DynamicTest.dynamicTest(operation + " HTTP " + status, () -> {
                int before=server.calls();
                server.handler=r -> FakeAiServer.Reply.json(status,error(status==429?"AI_BUSY":status==500?"MODEL_OUTPUT_INVALID":"AI_UNAVAILABLE"));
                var failure=assertThrows(AiClientException.class,()->{
                    if(operation.equals("I04"))client.getJobStatus(expected().aiJobId(),RID);
                    else client.getJobResult(expected().aiJobId(),RID);
                });
                assertEquals(status!=500,failure.retryable());
                assertEquals(before+1,server.calls(),"One transport call; retry scheduling belongs to the Worker");
            })));
    }
    @Test void missingOrExpiredJobDoesNotBecomeNewJob() {
        for(int status:List.of(404,410)) {
            server.handler=r -> FakeAiServer.Reply.json(status,error(status==404?"AI_JOB_NOT_FOUND":"RESULT_EXPIRED"));
            var e=assertThrows(AiClientException.class,()->client.getJobResult(expected().aiJobId(),RID));
            assertFalse(e.retryable());
        }
        assertTrue(server.requests.stream().allMatch(r -> r.method().equals("GET")));
    }
    @Test void refusesUnmappedFacilityBeforeSending() {
        var r=request(); var sc=scenario();
        var unknown=new com.whatif.scenario.model.NormalizedScenario(sc.programName(),sc.eventType(),sc.description(),"FAC_UNKNOWN",sc.startDate(),sc.endDate(),sc.operatingSchedule(),sc.fee(),sc.indoorOutdoor(),sc.targetAudience(),sc.confirmedAttributes());
        var e=assertThrows(AiClientException.class,()->client.createJob(new AiDtos.JobRequest(r.simulationId(),r.forecastOrigin(),r.dataSnapshotId(),r.modelVersion(),r.dataMode(),unknown,List.of()),RID));
        assertEquals(ApiErrorCode.UNSUPPORTED_FACILITY,e.code()); assertEquals(0,server.calls());
    }
    @Test void rejectsSilentTimeApplicationDuringPrecheck() {
        var inputs=objects(result().prediction().get("input_application"));
        var dtoInputs=inputs.stream().map(m -> new AiDtos.InputApplication((String)m.get("field"),"APPLIED",null)).toList();
        var response=new AiDtos.ValidateResponse(true,true,expected().dataSnapshotId(),expected().modelVersion(),List.of(),dtoInputs,List.of(),List.of(),expected().dataMode());
        server.handler=r -> FakeAiServer.Reply.json(200,AiJson.MAPPER.writeValueAsString(response));
        var e=assertThrows(AiClientException.class,()->client.validate(new AiDtos.ValidateRequest(scenario(),List.of(),expected().forecastOrigin(),expected().dataMode()),RID));
        assertEquals(ApiErrorCode.AI_RESPONSE_INVALID,e.code());
    }
    @Test void acceptsExplicitPartialApplicationAndUnsupportedPrecheck() {
        var inputs=objects(result().prediction().get("input_application")).stream()
                .map(m -> new AiDtos.InputApplication((String)m.get("field"),(String)m.get("status"),(String)m.get("reason_code"))).toList();
        for(boolean predictable:List.of(true,false)) {
            var response=new AiDtos.ValidateResponse(predictable,predictable,expected().dataSnapshotId(),expected().modelVersion(),
                    List.of(),inputs,List.of(),List.of(),expected().dataMode());
            server.handler=r -> FakeAiServer.Reply.json(200,AiJson.MAPPER.writeValueAsString(response));
            assertEquals(predictable,client.validate(new AiDtos.ValidateRequest(scenario(),List.of(),expected().forecastOrigin(),expected().dataMode()),RID).predictable());
        }
    }
    @Test void acceptanceCannotSwapPinnedModel() {
        server.handler=r -> FakeAiServer.Reply.json(202,accepted().replace("contract_test_composite","other_model"));
        var e=assertThrows(AiClientException.class,()->client.createJob(request(),RID));
        assertEquals(ApiErrorCode.AI_RESPONSE_INVALID,e.code()); assertFalse(e.retryable()); assertEquals(1,server.calls());
    }
    @Test void gatewayHtmlCanBeTransientButInternalCalculation500IsPermanent() {
        for(int status:List.of(503,500)) {
            server.handler=r -> FakeAiServer.Reply.json(status,"<html>gateway failure</html>");
            var e=assertThrows(AiClientException.class,()->client.createJob(request(),RID));
            assertEquals(status==503,e.retryable());
        }
    }
    @Test void unsupportedProgramIsRejectedBeforeSending() {
        var r=request(); var sc=scenario();
        var unsupported=new com.whatif.scenario.model.NormalizedScenario(sc.programName(),com.whatif.scenario.model.NormalizedScenario.EventType.EDUCATION,
                sc.description(),sc.facilityId(),sc.startDate(),sc.endDate(),sc.operatingSchedule(),sc.fee(),sc.indoorOutdoor(),sc.targetAudience(),sc.confirmedAttributes());
        var e=assertThrows(AiClientException.class,()->client.createJob(new AiDtos.JobRequest(r.simulationId(),r.forecastOrigin(),r.dataSnapshotId(),r.modelVersion(),r.dataMode(),unsupported,List.of()),RID));
        assertEquals(ApiErrorCode.OUT_OF_SUPPORTED_RANGE,e.code()); assertEquals(0,server.calls());
    }
}
