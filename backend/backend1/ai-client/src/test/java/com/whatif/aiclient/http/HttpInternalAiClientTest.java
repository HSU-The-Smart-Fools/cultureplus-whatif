package com.whatif.aiclient.http;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.common.DataMode;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.scenario.model.NormalizedScenario;
import com.whatif.scenario.model.ScenarioInput;
import com.whatif.scenario.stub.BasicScenarioValidator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** HttpInternalAiClient를 가짜 FastAPI(JDK HttpServer)에 붙여 확인한다. examples는 계약 패키지 원본을 읽는다. */
class HttpInternalAiClientTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String KEY = "sk-test-SECRET-7f3a9";
    static final String RID = "req_demo_001";
    static final LocalDate ORIGIN = LocalDate.parse("2026-10-14");
    static final Duration CONNECT = Duration.ofSeconds(1);
    static final Duration READ = Duration.ofMillis(300);
    static final Duration STRUCTURE_READ = Duration.ofMillis(1500);

    static final NormalizedScenario SCENARIO = new BasicScenarioValidator().validate(new ScenarioInput(
            "주말 미디어아트 특별전", "EXHIBITION", "주말 오후 실내에서 진행하는 미디어아트 전시", "FAC_DEMO_001", "2026-11-16", "2026-11-29",
            new ScenarioInput.Schedule(List.of("SAT", "SUN"), "14:00", "20:00", null),
            new ScenarioInput.FeeInput("PAID", 5000L, null, "PER_PERSON"), "INDOOR",
            new ScenarioInput.TargetAudienceInput(List.of("20S", "30S"), null), null, null, null)).normalized();
    static final AiDtos.StructureRequest STRUCTURE = new AiDtos.StructureRequest("주말 미디어아트 특별전", "EXHIBITION",
            "주말 오후 실내에서 진행하는 미디어아트 전시");
    static final AiDtos.ValidateRequest VALIDATE = new AiDtos.ValidateRequest(SCENARIO, List.of(), ORIGIN, DataMode.MOCK);
    static final AiDtos.JobRequest JOB = new AiDtos.JobRequest("SIM_DEMO_001", ORIGIN, "mock_20261014_v1", "mock_fixture_1.3",
            DataMode.MOCK, SCENARIO, List.of());

    FakeAiServer server;
    HttpInternalAiClient client;
    ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() throws IOException {
        server = new FakeAiServer();
        client = new HttpInternalAiClient(new AiClientSettings(server.baseUrl(), KEY, CONNECT, READ, STRUCTURE_READ));
        Logger l = (Logger) LoggerFactory.getLogger(HttpInternalAiClient.class);
        l.setLevel(Level.DEBUG);
        logs = new ListAppender<>();
        logs.start();
        l.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(HttpInternalAiClient.class)).detachAppender(logs);
        server.close();
    }

    static String example(String file) {
        try {
            return Files.readString(Path.of(System.getProperty("contract.examples"), file));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static String apiError(String code) {
        return "{\"error\":{\"code\":\"" + code + "\",\"message\":\"m\",\"field\":null,\"details\":{},\"request_id\":\"" + RID + "\"}}";
    }

    void reply(int status, String body) { server.handler = r -> FakeAiServer.Reply.json(status, body); }

    /** 작업별 호출(성공 응답은 쓰지 않는 경우). */
    List<Executable> allCalls() {
        return List.of(() -> client.structure(STRUCTURE, RID), () -> client.validate(VALIDATE, RID), () -> client.createJob(JOB, RID),
                () -> client.getJobStatus("JOB_DEMO_001", RID), () -> client.getJobResult("JOB_DEMO_001", RID), client::health);
    }

    static AiClientException fails(Executable call) { return assertThrows(AiClientException.class, call); }

    // ---------- 1. 요청 ----------

    @Test
    @DisplayName("[1] 요청 본문이 examples 04·12·14와 JSON 트리로 같고, 경로·메서드·헤더가 계약대로다")
    void requestsMatchContract() {
        server.handler = r -> switch (r.rawPath()) {
            case "/internal/ai/v1/plans/structure" -> FakeAiServer.Reply.json(200,
                    "{\"dictionary_version\":\"mock_dictionary_1.2\",\"attributes\":[],\"data_mode\":\"MOCK\"}");
            case "/internal/ai/v1/simulations/validate" -> FakeAiServer.Reply.json(200, example("13_internal_validate_response.json"));
            case "/internal/ai/v1/simulation-jobs" -> FakeAiServer.Reply.json(202, example("15_internal_job_accepted.json"));
            case "/internal/ai/v1/simulation-jobs/JOB_DEMO_001/status" -> FakeAiServer.Reply.json(200, example("16_internal_job_status.json"));
            case "/internal/ai/v1/simulation-jobs/JOB_DEMO_001/result" -> FakeAiServer.Reply.json(200, example("17_internal_job_result.json"));
            case "/internal/health" -> FakeAiServer.Reply.json(200, example("18_internal_health.json"));
            default -> FakeAiServer.Reply.json(404, apiError("NOT_FOUND"));
        };
        client.structure(STRUCTURE, RID);
        client.validate(VALIDATE, RID);
        client.createJob(JOB, RID);
        client.getJobStatus("JOB_DEMO_001", RID);
        client.getJobResult("JOB_DEMO_001", RID);
        client.health();

        List<FakeAiServer.Recorded> rs = server.requests;
        assertEquals(6, rs.size());
        assertEquals(List.of("POST /internal/ai/v1/plans/structure", "POST /internal/ai/v1/simulations/validate",
                "POST /internal/ai/v1/simulation-jobs", "GET /internal/ai/v1/simulation-jobs/JOB_DEMO_001/status",
                "GET /internal/ai/v1/simulation-jobs/JOB_DEMO_001/result", "GET /internal/health"),
                rs.stream().map(r -> r.method() + " " + r.rawPath()).toList());

        JsonNode structure04 = JSON.readTree(example("04_structure_request.json"));
        assertEquals(structure04, JSON.readTree(rs.get(0).body()), "I01 = examples/04 (StructureRequest)");
        assertEquals(JSON.readTree(example("12_internal_validate_request.json")), JSON.readTree(rs.get(1).body()), "I02 = examples/12");
        assertEquals(JSON.readTree(example("14_internal_job_request.json")), JSON.readTree(rs.get(2).body()), "I03 = examples/14");
        for (int i = 3; i < 6; i++) assertEquals("", rs.get(i).body());

        for (FakeAiServer.Recorded r : rs) {
            assertEquals(KEY, r.headers().getFirst("X-Internal-Api-Key"), r.rawPath());
            boolean health = r.rawPath().equals("/internal/health");
            assertEquals(health ? null : RID, r.headers().getFirst("X-Request-Id"), r.rawPath());
            if (r.method().equals("POST")) assertTrue(r.headers().getFirst("Content-Type").startsWith("application/json"));
        }
    }

    @Test
    @DisplayName("[1] 보내는 요청 본문은 계약 요청 스키마(StructureRequest·AIValidateRequest·AIJobRequest)도 통과한다")
    void requestBodiesPassRequestSchemas() {
        OpenApiResponseValidator v = OpenApiResponseValidator.fromClasspath();
        assertEquals(List.of(), v.validate("StructureRequest", JSON.readTree(AiJson.MAPPER.writeValueAsString(STRUCTURE))));
        assertEquals(List.of(), v.validate("AIValidateRequest", JSON.readTree(AiJson.MAPPER.writeValueAsString(VALIDATE))));
        assertEquals(List.of(), v.validate("AIJobRequest", JSON.readTree(AiJson.MAPPER.writeValueAsString(JOB))));
    }

    @Test
    @DisplayName("[1] ai_job_id는 경로 세그먼트로 인코딩한다")
    void jobIdIsEncoded() {
        reply(200, example("16_internal_job_status.json").replace("JOB_DEMO_001", "JOB 1/x"));
        client.getJobStatus("JOB 1/x", RID);
        assertEquals("/internal/ai/v1/simulation-jobs/JOB%201%2Fx/status", server.last().rawPath());
    }

    // ---------- 2·3. 응답 ----------

    @Test
    @DisplayName("[2] examples 13·15·16·17·18·26 응답을 DTO로 읽는다")
    void responsesDeserialize() {
        reply(200, example("13_internal_validate_response.json"));
        AiDtos.ValidateResponse v = client.validate(VALIDATE, RID);
        assertTrue(v.facilitySupported() && v.predictable());
        assertEquals("mock_20261014_v1", v.dataSnapshotId());
        assertEquals(List.of("mock_fallback_1.3"), v.fallbackModelVersions());
        assertEquals(11, v.inputs().size());
        assertEquals("MOCK_FIXTURE_NOT_MODEL", v.inputs().get(1).reasonCode());
        assertEquals("MOCK_ONLY", v.warnings().get(0).code());
        assertNull(v.warnings().get(0).field());

        reply(202, example("15_internal_job_accepted.json"));
        AiDtos.JobAccepted a = client.createJob(JOB, RID);
        assertEquals(new AiDtos.JobAccepted("JOB_DEMO_001", "SIM_DEMO_001", "ACCEPTED", "mock_20261014_v1", "mock_fixture_1.3",
                DataMode.MOCK), a);

        reply(200, example("16_internal_job_status.json"));
        AiDtos.JobStatus s = client.getJobStatus("JOB_DEMO_001", RID);
        assertEquals("COMPLETED", s.status());
        assertEquals(100, s.progress());
        assertEquals(new AiDtos.Step("SAVE_RESULT", "COMPLETED"), s.steps().get(2));
        assertNull(s.error());

        for (String[] e : new String[][]{{"17_internal_job_result.json", "COMPLETED"}, {"26_internal_job_result_fallback.json", "FALLBACK"}}) {
            reply(200, example(e[0]));
            AiDtos.JobResult r = client.getJobResult("JOB_DEMO_001", RID);
            assertEquals(e[1], r.status());
            assertEquals(ORIGIN, r.forecastOrigin());
            assertEquals(DataMode.MOCK, r.dataMode());
            Object prediction = JSON.readTree(example(e[0])).get("prediction");
            assertEquals(prediction, JSON.valueToTree(r.prediction()), e[0] + " prediction 트리 보존");
        }

        reply(200, example("18_internal_health.json"));
        assertEquals(new AiDtos.Health("READY", "cultureplus-ai", DataMode.MOCK, "mock_fixture_1.3"), client.health());

        reply(200, "{\"dictionary_version\":\"mock_dictionary_1.2\",\"attributes\":[],\"data_mode\":\"MOCK\"}");
        assertEquals(new AiDtos.AttributeCandidates("mock_dictionary_1.2", List.of(), DataMode.MOCK), client.structure(STRUCTURE, RID));
    }

    @Test
    @DisplayName("[3] I04 200 UNSUPPORTED는 예외가 아니라 JobStatus로 돌려준다(error.details 추가 키 허용)")
    void unsupportedIsStatus() {
        ObjectNode body = (ObjectNode) JSON.readTree(example("16_internal_job_status.json"));
        body.put("status", "UNSUPPORTED").put("progress", 0);
        ObjectNode err = body.putObject("error");
        err.put("code", "UNSUPPORTED_MOCK_SCENARIO").put("message", "MOCK 고정 조건이 아닙니다.").put("field", "start_date")
                .put("request_id", RID);
        err.putObject("details").put("reason_code", "OUT_OF_MOCK_SCOPE").put("any_extra", 1);
        reply(200, body.toString());
        AiDtos.JobStatus s = client.getJobStatus("JOB_DEMO_001", RID);
        assertEquals("UNSUPPORTED", s.status());
        assertEquals("UNSUPPORTED_MOCK_SCENARIO", s.error().get("code"));
        assertEquals("start_date", s.error().get("field"));
    }

    // ---------- 응답 형식 오류 → AI_RESPONSE_INVALID ----------

    @Test
    @DisplayName("스키마 위반·JSON 오류·빈 본문·중복 키·뒤 군더더기·계약과 다른 성공 코드는 AI_RESPONSE_INVALID(retryable=false)")
    void malformedResponsesAreInvalid() {
        String ok16 = example("16_internal_job_status.json");
        String[][] bad = {
                {"200", ok16.replaceFirst("\\{", "{\"zz_unknown\":1,")},       // 모르는 키(전역 JsonMapper였다면 400으로 샐 수 있는 경우)
                {"200", ok16.replace("\"progress\": 100", "\"progress\": \"100\"")},
                {"200", ok16.replace("\"progress\": 100", "\"progress\": 100.0")},
                {"200", ok16.replace("\"error\": null", "\"error\": null, \"error\": null")},
                {"200", ok16 + " trailing"},
                {"200", "{\"ai_job_id\":"},
                {"200", ""},
                {"200", "null"},
                {"201", ok16},
        };
        for (String[] b : bad) {
            reply(Integer.parseInt(b[0]), b[1]);
            AiClientException e = fails(() -> client.getJobStatus("JOB_DEMO_001", RID));
            assertEquals(ApiErrorCode.AI_RESPONSE_INVALID, e.code(), b[1]);
            assertFalse(e.retryable());
            assertNull(e.aiCode());
        }
        reply(200, example("15_internal_job_accepted.json"));
        assertEquals(ApiErrorCode.AI_RESPONSE_INVALID, fails(() -> client.createJob(JOB, RID)).code(), "I03은 202만 성공");
    }

    // ---------- 5. timeout ----------

    @Test
    @DisplayName("[5] read timeout: 일반 경로는 readTimeout, I01만 structureReadTimeout")
    void readTimeoutPerOperation() {
        String cand = "{\"dictionary_version\":\"d\",\"attributes\":[],\"data_mode\":\"MOCK\"}";
        server.handler = r -> FakeAiServer.Reply.delayed(200, cand, 800);   // READ(300ms) < 800ms < STRUCTURE_READ(1500ms)
        assertEquals("d", client.structure(STRUCTURE, RID).dictionaryVersion());

        server.handler = r -> FakeAiServer.Reply.delayed(200, example("13_internal_validate_response.json"), 800);
        AiClientException e = fails(() -> client.validate(VALIDATE, RID));
        assertEquals(ApiErrorCode.AI_TIMEOUT, e.code());
        assertFalse(e.retryable());

        server.handler = r -> FakeAiServer.Reply.delayed(200, cand, 2500);
        long t0 = System.nanoTime();
        assertEquals(ApiErrorCode.AI_TIMEOUT, fails(() -> client.structure(STRUCTURE, RID)).code());
        assertTrue(Duration.ofNanos(System.nanoTime() - t0).compareTo(Duration.ofMillis(2400)) < 0, "I01 상한 1.5s에서 끊김");

        server.handler = r -> FakeAiServer.Reply.delayed(200, example("16_internal_job_status.json"), 800);
        e = fails(() -> client.getJobStatus("JOB_DEMO_001", RID));
        assertEquals(ApiErrorCode.AI_TIMEOUT, e.code());
        assertTrue(e.retryable(), "I04 timeout은 retryable");
    }

    @Test
    @DisplayName("[5] 헤더 뒤 본문이 멈추면 전체 상한(connect+read)에서 AI_TIMEOUT")
    void stalledBodyTimesOut() {
        server.handler = r -> new FakeAiServer.Reply(200, example("17_internal_job_result.json"), 4000, true);
        long t0 = System.nanoTime();
        AiClientException e = fails(() -> client.getJobResult("JOB_DEMO_001", RID));
        assertEquals(ApiErrorCode.AI_TIMEOUT, e.code());
        assertTrue(e.retryable());
        assertTrue(Duration.ofNanos(System.nanoTime() - t0).compareTo(Duration.ofMillis(3000)) < 0);
    }

    @Test
    @DisplayName("[5] connect timeout은 AI_UNAVAILABLE(HttpConnectTimeoutException은 HttpTimeoutException의 하위형이라 먼저 가른다)")
    void connectTimeoutIsUnavailable() {
        AiClientException e = AiErrorMapper.unavailable(AiOperation.I02, "connect timeout",
                new java.net.http.HttpConnectTimeoutException("x"));
        assertEquals(ApiErrorCode.AI_UNAVAILABLE, e.code());
        assertFalse(e.retryable());
        assertTrue(AiErrorMapper.unavailable(AiOperation.I05, "connect timeout", null).retryable());
    }

    // ---------- 6. 연결 실패·5xx ----------

    @Test
    @DisplayName("[6] 연결 거부는 AI_UNAVAILABLE, retryable은 I04·I05만 true")
    void connectionRefused() throws IOException {
        int port;
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { port = s.getLocalPort(); }
        HttpInternalAiClient dead = new HttpInternalAiClient(
                new AiClientSettings(URI.create("http://127.0.0.1:" + port), KEY, CONNECT, READ, STRUCTURE_READ));
        List<Executable> calls = List.of(() -> dead.structure(STRUCTURE, RID), () -> dead.validate(VALIDATE, RID),
                () -> dead.createJob(JOB, RID), () -> dead.getJobStatus("J", RID), () -> dead.getJobResult("J", RID), dead::health);
        boolean[] retryable = {false, false, false, true, true, false};
        for (int i = 0; i < calls.size(); i++) {
            AiClientException e = fails(calls.get(i));
            assertEquals(ApiErrorCode.AI_UNAVAILABLE, e.code());
            assertEquals(retryable[i], e.retryable(), "op " + i);
        }
    }

    @Test
    @DisplayName("[6] 500·503(ApiError 본문 또는 HTML)은 AI_UNAVAILABLE. aiCode는 ApiError일 때만 원래 코드")
    void serverErrors() {
        boolean[] retryable = {false, false, false, true, true, false};
        for (int status : new int[]{500, 503}) {
            for (String body : new String[]{apiError("INTERNAL_ERROR"), "<html>bad gateway</html>"}) {
                reply(status, body);
                List<Executable> calls = allCalls();
                for (int i = 0; i < calls.size(); i++) {
                    AiClientException e = fails(calls.get(i));
                    assertEquals(ApiErrorCode.AI_UNAVAILABLE, e.code(), status + " " + body);
                    assertEquals(retryable[i], e.retryable());
                    assertEquals(body.startsWith("{") ? "INTERNAL_ERROR" : null, e.aiCode());
                }
            }
        }
    }

    // ---------- 7. 호출 횟수 ----------

    @Test
    @DisplayName("[7] 실패해도 서버 호출은 1회(클라이언트 자동 재시도 없음). I03 timeout 포함")
    void exactlyOneServerCallPerFailure() throws InterruptedException {
        List<Consumer<FakeAiServer>> failures = List.of(
                s -> s.handler = r -> FakeAiServer.Reply.json(500, apiError("INTERNAL_ERROR")),
                s -> s.handler = r -> FakeAiServer.Reply.json(503, "<html/>"),
                s -> s.handler = r -> FakeAiServer.Reply.json(200, "{bad"),
                s -> s.handler = r -> FakeAiServer.Reply.json(409, apiError("IDEMPOTENCY_CONFLICT")));
        for (Consumer<FakeAiServer> f : failures) {
            f.accept(server);
            List<Executable> calls = allCalls();
            for (Executable c : calls) {
                int before = server.calls();
                fails(c);
                assertEquals(before + 1, server.calls());
            }
        }
        server.handler = r -> FakeAiServer.Reply.delayed(202, example("15_internal_job_accepted.json"), 1000);
        int before = server.calls();
        assertEquals(ApiErrorCode.AI_TIMEOUT, fails(() -> client.createJob(JOB, RID)).code());
        Thread.sleep(1500);   // 서버 응답이 끝난 뒤에도 재전송이 없는지
        assertEquals(before + 1, server.calls(), "I03 timeout 뒤 재전송 없음");
        assertFalse(fails(() -> client.createJob(JOB, RID)).retryable(), "I03 timeout은 retryable=false");
    }

    // ---------- 8. 4xx (CONTRACT 8장 내부 API 4xx 잠정 규칙 O-09~O-11) ----------

    @Test
    @DisplayName("[8] 4xx 잠정 매핑: I03 409, I04·I05 404, I05 409, I03·I05 422, 400·401·403. I05 409만 retryable, aiCode=원래 코드")
    void clientErrorMapping() {
        record Case(String op, int status, String aiCode, ApiErrorCode expected, boolean retryable) { }
        List<Case> cases = List.of(
                new Case("I03", 409, "IDEMPOTENCY_CONFLICT", ApiErrorCode.IDEMPOTENCY_CONFLICT, false),
                new Case("I04", 404, "AI_JOB_NOT_FOUND", ApiErrorCode.AI_UNAVAILABLE, false),
                new Case("I05", 404, "AI_JOB_NOT_FOUND", ApiErrorCode.AI_UNAVAILABLE, false),
                new Case("I05", 409, "RESULT_NOT_READY", ApiErrorCode.AI_UNAVAILABLE, true),
                new Case("I03", 422, "UNSUPPORTED_MOCK_SCENARIO", ApiErrorCode.UNSUPPORTED_MOCK_SCENARIO, false),
                new Case("I03", 422, "UNSUPPORTED_TARGET_WEEK", ApiErrorCode.UNSUPPORTED_TARGET_WEEK, false),
                new Case("I03", 422, "SOMETHING_NEW", ApiErrorCode.AI_RESPONSE_INVALID, false),
                new Case("I05", 422, "UNSUPPORTED_TARGET_WEEK", ApiErrorCode.AI_RESPONSE_INVALID, false),
                new Case("I05", 422, "UNSUPPORTED_FACILITY", ApiErrorCode.AI_RESPONSE_INVALID, false),
                new Case("I05", 422, "SOMETHING_NEW", ApiErrorCode.AI_RESPONSE_INVALID, false),
                new Case("I02", 400, "VALIDATION_ERROR", ApiErrorCode.AI_UNAVAILABLE, false),
                new Case("I04", 401, "UNAUTHORIZED", ApiErrorCode.AI_UNAVAILABLE, false),
                new Case("I01", 403, "FORBIDDEN", ApiErrorCode.AI_UNAVAILABLE, false));
        for (Case c : cases) {
            reply(c.status(), apiError(c.aiCode()));
            Executable call = switch (c.op()) {
                case "I01" -> () -> client.structure(STRUCTURE, RID);
                case "I02" -> () -> client.validate(VALIDATE, RID);
                case "I03" -> () -> client.createJob(JOB, RID);
                case "I04" -> () -> client.getJobStatus("JOB_DEMO_001", RID);
                default -> () -> client.getJobResult("JOB_DEMO_001", RID);
            };
            AiClientException e = fails(call);
            assertEquals(c.expected(), e.code(), c.toString());
            assertEquals(c.aiCode(), e.aiCode(), c.toString());
            assertEquals(c.retryable(), e.retryable(), c.toString());
        }
        reply(404, "<html>not found</html>");
        AiClientException e = fails(() -> client.getJobStatus("JOB_DEMO_001", RID));
        assertEquals(ApiErrorCode.AI_RESPONSE_INVALID, e.code(), "4xx인데 본문이 ApiError가 아님");
        assertNull(e.aiCode());
        reply(409, "{\"error\":{\"code\":\"IDEMPOTENCY_CONFLICT\"}}");
        assertEquals(ApiErrorCode.AI_RESPONSE_INVALID, fails(() -> client.createJob(JOB, RID)).code(), "ApiError 필수 키 누락");
    }

    @Test
    @DisplayName("[8] I05 422 → AI_RESPONSE_INVALID, aiCode=원래 코드(UNSUPPORTED는 I04만 판정, O-10)")
    void i05UnprocessableIsResponseInvalid() {
        reply(422, apiError("UNSUPPORTED_TARGET_WEEK"));
        AiClientException e = fails(() -> client.getJobResult("JOB_DEMO_001", RID));
        assertEquals(ApiErrorCode.AI_RESPONSE_INVALID, e.code());
        assertEquals("UNSUPPORTED_TARGET_WEEK", e.aiCode());
        assertFalse(e.retryable());
    }

    @Test
    @DisplayName("[8] I05 409 → AI_UNAVAILABLE, aiCode=RESULT_NOT_READY 그대로, retryable=true(B2 schedulePoll이 aiCode로 분기, O-10)")
    void i05ResultNotReadyIsRetryablePoll() {
        reply(409, apiError("RESULT_NOT_READY"));
        AiClientException e = fails(() -> client.getJobResult("JOB_DEMO_001", RID));
        assertEquals(ApiErrorCode.AI_UNAVAILABLE, e.code());
        assertEquals("RESULT_NOT_READY", e.aiCode());
        assertTrue(e.retryable());
    }

    @Test
    @DisplayName("[8] I05 409 다른 코드 → AI_RESPONSE_INVALID, aiCode=원래 코드, retryable=false(O-10은 RESULT_NOT_READY만)")
    void i05ConflictWithOtherCodeIsResponseInvalid() {
        reply(409, apiError("SOMETHING_NEW"));
        AiClientException e = fails(() -> client.getJobResult("JOB_DEMO_001", RID));
        assertEquals(ApiErrorCode.AI_RESPONSE_INVALID, e.code());
        assertEquals("SOMETHING_NEW", e.aiCode());
        assertFalse(e.retryable());
    }

    @Test
    @DisplayName("[8] I05 409 빈 본문 → AI_RESPONSE_INVALID, aiCode=null, retryable=false")
    void i05ConflictWithoutBodyIsResponseInvalid() {
        reply(409, "");
        AiClientException e = fails(() -> client.getJobResult("JOB_DEMO_001", RID));
        assertEquals(ApiErrorCode.AI_RESPONSE_INVALID, e.code());
        assertNull(e.aiCode());
        assertFalse(e.retryable());
    }

    @Test
    @DisplayName("[8] I04·I05 404 → AI_UNAVAILABLE, aiCode=AI_JOB_NOT_FOUND, retryable=false(O-10, 변경 없음 고정)")
    void jobNotFoundIsUnavailableNotRetryable() {
        reply(404, apiError("AI_JOB_NOT_FOUND"));
        for (Executable call : List.<Executable>of(() -> client.getJobStatus("JOB_DEMO_001", RID),
                () -> client.getJobResult("JOB_DEMO_001", RID))) {
            AiClientException e = fails(call);
            assertEquals(ApiErrorCode.AI_UNAVAILABLE, e.code());
            assertEquals("AI_JOB_NOT_FOUND", e.aiCode());
            assertFalse(e.retryable());
        }
    }

    // ---------- 9. 키 노출 ----------

    @Test
    @DisplayName("[9] API 키가 로그·예외 메시지(원인 포함)·toString에 나오지 않는다")
    void keyNeverLeaks() {
        List<String> texts = new ArrayList<>();
        List<Consumer<FakeAiServer>> scenarios = List.of(
                s -> s.handler = r -> FakeAiServer.Reply.json(200, example("16_internal_job_status.json")),
                s -> s.handler = r -> FakeAiServer.Reply.json(500, apiError("INTERNAL_ERROR")),
                s -> s.handler = r -> FakeAiServer.Reply.json(401, apiError("UNAUTHORIZED")),
                s -> s.handler = r -> FakeAiServer.Reply.json(200, "{\"x\":\"" + r.headers().getFirst("X-Internal-Api-Key") + "\"}"),
                s -> s.handler = r -> FakeAiServer.Reply.json(200, "{bad " + r.headers().getFirst("X-Internal-Api-Key")),
                s -> s.handler = r -> FakeAiServer.Reply.delayed(200, "{}", 800));
        for (Consumer<FakeAiServer> sc : scenarios) {
            sc.accept(server);
            for (Executable c : allCalls()) {
                try {
                    c.execute();
                } catch (AiClientException e) {
                    for (Throwable t = e; t != null; t = t.getCause()) texts.add(t.toString());
                } catch (Throwable t) {
                    texts.add(t.toString());
                }
            }
        }
        for (ILoggingEvent ev : logs.list) {
            texts.add(ev.getFormattedMessage());
            if (ev.getThrowableProxy() != null) texts.add(ev.getThrowableProxy().getMessage());
        }
        AiClientSettings settings = new AiClientSettings(server.baseUrl(), KEY, CONNECT, READ, STRUCTURE_READ);
        texts.add(settings.toString());
        texts.add(client.toString());
        assertTrue(logs.list.size() >= 30, "logs " + logs.list.size());
        assertTrue(server.requests.stream().allMatch(r -> KEY.equals(r.headers().getFirst("X-Internal-Api-Key"))));
        for (String t : texts) assertFalse(t.contains(KEY) || t.contains("SECRET"), t);
        assertTrue(settings.toString().contains("apiKey=***"));
    }

    @Test
    @DisplayName("[9] 로그 한 줄에는 작업·메서드·경로·상태·소요 시간·requestId만 있다(헤더·본문 없음)")
    void logLineShape() {
        reply(500, apiError("INTERNAL_ERROR"));
        fails(() -> client.getJobStatus("JOB_DEMO_001", RID));
        String line = logs.list.get(logs.list.size() - 1).getFormattedMessage();
        assertTrue(line.matches("AI I04 GET /internal/ai/v1/simulation-jobs/JOB_DEMO_001/status -> 500 AI_UNAVAILABLE "
                + "aiCode=INTERNAL_ERROR \\d+ms requestId=req_demo_001"), line);
    }

    @Test
    @DisplayName("설정: 키가 비었거나 URL이 http(s)가 아니거나 timeout이 0 이하면 생성 실패")
    void settingsValidation() {
        URI u = URI.create("http://ai:8000");
        assertThrows(IllegalArgumentException.class, () -> AiClientSettings.of(u, ""));
        assertThrows(IllegalArgumentException.class, () -> AiClientSettings.of(u, "  "));
        assertThrows(IllegalArgumentException.class, () -> AiClientSettings.of(u, null));
        assertThrows(IllegalArgumentException.class, () -> AiClientSettings.of(URI.create("ftp://ai"), "k"));
        assertThrows(IllegalArgumentException.class, () -> new AiClientSettings(u, "k", Duration.ZERO, READ, READ));
        AiClientSettings d = AiClientSettings.of(u, "k");
        assertEquals(List.of(Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(30)),
                List.of(d.connectTimeout(), d.readTimeout(), d.structureReadTimeout()));
        assertThrows(NullPointerException.class, () -> client.getJobStatus("J", null), "requestId null 금지");
    }
}
