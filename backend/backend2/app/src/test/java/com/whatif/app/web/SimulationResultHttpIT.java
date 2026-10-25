package com.whatif.app.web;

import com.whatif.aiclient.api.AiResultValidator;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.common.DataMode;
import com.whatif.simulation.domain.plan.PlanState;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.RetryBackoff;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.PlanRepository;
import com.whatif.simulation.persistence.PlanRow;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationResultRepository;
import com.whatif.simulation.persistence.SimulationResultRow;
import com.whatif.simulation.persistence.SimulationRow;
import com.whatif.simulation.worker.SimulationWorker;
import com.whatif.simulation.worker.TickResult;
import com.whatif.simulation.worker.WorkerDependencies;
import com.whatif.simulation.worker.WorkerSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P08 실제 HTTP 시험: 앱 전체 + 일회용 PostgreSQL. 상태별 행은 Repository로 직접 만들고(CHECK 제약을 만족하는 조합),
 * E2E는 P06 → worker → P08로 확인한다. 응답 본문은 OpenAPI 스키마 검사용으로 남긴다.
 */
@Tag("app-it")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"whatif.data-mode=MOCK", "whatif.demo-forecast-origin=2026-10-14", "whatif.worker.enabled=false"})
class SimulationResultHttpIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("WHATIF_IT_DB_URL"));
        registry.add("spring.datasource.username", () -> System.getenv("WHATIF_IT_DB_USER"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("WHATIF_IT_DB_PASSWORD", ""));
    }

    @TestConfiguration
    static class AiOverride {
        @Bean
        @Primary
        SwitchableAiClient switchableAiClient(@Qualifier("internalAiClient") InternalAiClient fixture) {
            return new SwitchableAiClient(fixture);
        }
    }

    @LocalServerPort
    int port;
    @Autowired
    SwitchableAiClient ai;
    @Autowired
    SimulationRepository simulations;
    @Autowired
    PlanRepository plans;
    @Autowired
    SimulationResultRepository results;
    @Autowired
    AiResultValidator resultValidator;
    @Autowired
    PlatformTransactionManager transactionManager;
    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    record Reply(int status, String requestIdHeader, JsonNode body, String raw) {
    }

    @BeforeEach
    void clean() {
        ai.reset();
        jdbc.execute("TRUNCATE simulation_result, simulation, plan");
    }

    @AfterEach
    void cleanAfter() {
        jdbc.execute("TRUNCATE simulation_result, simulation, plan");
    }

    // ---------------- 도구 ----------------

    private static String example(String name) {
        try {
            return Files.readString(Path.of(System.getProperty("contract.examples"), name), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private Reply get(String simulationId, String requestId) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/api/v1/simulations/" + simulationId + "/result")).GET();
        if (requestId != null) {
            b.header("X-Request-Id", requestId);
        }
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return new Reply(r.statusCode(), r.headers().firstValue("X-Request-Id").orElse(null), JSON.readTree(r.body()), r.body());
    }

    private Reply get(String simulationId) throws Exception {
        return get(simulationId, null);
    }

    private static void keep(String schema, String name, Reply reply) throws IOException {
        Path dir = Path.of(System.getProperty("whatif.it.responses"));
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(schema + "__p08_" + name + ".json"), reply.raw(), StandardCharsets.UTF_8);
    }

    private static void assertError(Reply r, int status, String code) {
        assertEquals(status, r.status(), () -> "body: " + r.body());
        assertEquals(Set.of("error"), names(r.body()));
        JsonNode e = r.body().get("error");
        assertEquals(Set.of("code", "message", "field", "details", "request_id"), names(e));
        assertEquals(code, e.get("code").asString());
        assertEquals(code, e.get("message").asString());
        assertEquals(r.requestIdHeader(), e.get("request_id").asString());
    }

    private static Set<String> names(JsonNode node) {
        Set<String> s = new TreeSet<>();
        node.propertyNames().forEach(s::add);
        return s;
    }

    private String snapshot() {
        return jdbc.queryForObject("""
                SELECT (SELECT coalesce(md5(string_agg(p::text, '|' ORDER BY p.plan_id)), '-') FROM plan p) || '/' ||
                       (SELECT coalesce(md5(string_agg(s::text, '|' ORDER BY s.simulation_id)), '-') FROM simulation s) || '/' ||
                       (SELECT coalesce(md5(string_agg(r::text, '|' ORDER BY r.simulation_id)), '-') FROM simulation_result r)""",
                String.class);
    }

    /** CHECK 제약에 맞는 상태별 행(접수 snapshot은 결과 조회와 무관해 최소값). */
    private void insert(String id, SimulationStatus status, int progress, SimulationStep currentStep,
                        SimulationStep failedStep, String errorJson, DispatchState dispatch, String aiJobId) {
        Instant t = Instant.now().truncatedTo(ChronoUnit.MICROS).minusSeconds(60);
        plans.insert(new PlanRow("PLN_" + id, 1, PlanState.SEALED, null, "[]", null, "{\"facility_id\":\"FAC_DEMO_001\"}", t, t));
        simulations.insert(new SimulationRow(id, "PLN_" + id, "KEY_P08_" + id, "0".repeat(64), "REQ_P08_" + id, "{}", "{}",
                "{}", "{}", "[]", aiJobId, DataMode.MOCK, LocalDate.parse("2026-10-14"), "mock_20261014_v1",
                "mock_fixture_1.3", status, progress, currentStep, failedStep, errorJson, t, t, t.plusSeconds(180),
                dispatch, 0, t, null, 3L));
    }

    private void insertDone(String id, SimulationStatus status, String publicResult) {
        insert(id, status, 100, null, null, null, DispatchState.DONE, "JOB_" + id);
        results.insert(new SimulationResultRow(id, publicResult, "{\"ai_job_id\":\"JOB_" + id + "\"}", Instant.now()));
    }

    /** examples/11을 이 Simulation의 ID로. */
    private static String completedResult(String id) {
        return example("11_simulation_result_response.json").replace("SIM_DEMO_001", id).replace("PLN_DEMO_001", "PLN_" + id);
    }

    /** examples/11 봉투 + examples/26 prediction(FALLBACK). */
    private static String fallbackResult(String id) {
        ObjectNode result = (ObjectNode) JSON.readTree(completedResult(id));
        JsonNode prediction = JSON.readTree(example("26_internal_job_result_fallback.json")).get("prediction");
        prediction.propertyNames().forEach(k -> result.set(k, prediction.get(k)));
        result.put("status", "FALLBACK");
        return JSON.writeValueAsString(result);
    }

    // ---------------- 200 ----------------

    @Test
    @DisplayName("COMPLETED → 200, 저장된 public_result_jsonb와 구조·값이 같다(문자열 이중 인코딩 없음, 객체 키 순서 무관)")
    void completed() throws Exception {
        insertDone("SIM_C", SimulationStatus.COMPLETED, completedResult("SIM_C"));
        Reply r = get("SIM_C", "REQ_P08_GET_C");
        keep("SimulationResult", "completed", r);
        assertEquals(200, r.status());
        assertTrue(r.body().isObject(), "a JSON object, not a JSON string");
        JsonNode stored = JSON.readTree(results.findBySimulationId("SIM_C").orElseThrow().publicResultJson());
        assertEquals(stored, r.body());
        assertEquals(JSON.readTree(completedResult("SIM_C")), r.body());
        assertEquals(27, r.body().size());
        assertEquals("REQ_P08_GET_C", r.requestIdHeader());
    }

    @Test
    @DisplayName("FALLBACK → 200, 실행 모델·fallback_reason_code 그대로")
    void fallback() throws Exception {
        insertDone("SIM_F", SimulationStatus.FALLBACK, fallbackResult("SIM_F"));
        Reply r = get("SIM_F");
        keep("SimulationResult", "fallback", r);
        assertEquals(200, r.status());
        assertEquals(JSON.readTree(fallbackResult("SIM_F")), r.body());
        assertEquals("FALLBACK", r.body().get("status").asString());
        assertEquals("mock_fallback_1.3", r.body().get("executed_model_version").asString());
        assertEquals("PRIMARY_MODEL_UNAVAILABLE", r.body().get("fallback_reason_code").asString());
    }

    @Test
    @DisplayName("배열 순서 보존·객체 키 순서 무관·숫자 표기 보존: 주차를 거꾸로 저장하면 그 순서 그대로, 다시 정렬하지 않는다")
    void storedOrderAndNumbersPreserved() throws Exception {
        ObjectNode result = (ObjectNode) JSON.readTree(completedResult("SIM_O"));
        ArrayNode weeks = (ArrayNode) result.get("weekly_predictions");
        JsonNode first = weeks.get(0).deepCopy();
        weeks.remove(0);
        weeks.add(first);
        // 키를 거꾸로 써서 저장한다(PostgreSQL jsonb가 키 순서를 정규화해도 값은 같아야 한다).
        ObjectNode reversedKeys = JSON.createObjectNode();
        java.util.List<String> keys = new java.util.ArrayList<>(names(result));
        java.util.Collections.reverse(keys);
        keys.forEach(k -> reversedKeys.set(k, result.get(k)));
        insertDone("SIM_O", SimulationStatus.COMPLETED, JSON.writeValueAsString(reversedKeys));

        Reply r = get("SIM_O");
        assertEquals(200, r.status());
        assertEquals(result, r.body(), "same structure and values");
        assertEquals("2026-11-23", r.body().get("weekly_predictions").get(0).get("week").get("start_date").asString());
        assertEquals("2026-11-16", r.body().get("weekly_predictions").get(1).get("week").get("start_date").asString());
        assertTrue(r.raw().contains("17.07") && r.raw().contains("15.7"), "decimal values unchanged: " + r.raw().length());
    }

    @Test
    @DisplayName("같은 결과를 여러 번 조회해도 응답이 같고, 조회 전후 plan·simulation·simulation_result가 바뀌지 않는다")
    void repeatableAndReadOnly() throws Exception {
        insertDone("SIM_R", SimulationStatus.COMPLETED, completedResult("SIM_R"));
        insert("SIM_Q", SimulationStatus.QUEUED, 0, null, null, null, DispatchState.PENDING, null);
        insert("SIM_X", SimulationStatus.FAILED, 55, null, SimulationStep.PREDICT, "{\"code\":\"AI_TIMEOUT\"}",
                DispatchState.DONE, "JOB_X");
        String before = snapshot();

        Reply a = get("SIM_R");
        Reply b = get("SIM_R");
        assertEquals(a.body(), b.body());
        assertEquals(409, get("SIM_Q").status());
        assertEquals(500, get("SIM_X").status());
        assertEquals(404, get("SIM_NONE").status());
        assertEquals(before, snapshot());
        assertEquals(0, ai.validateCalls() + ai.otherCalls.size(), "P08 never calls AI");
    }

    // ---------------- 오류 ----------------

    @Test
    @DisplayName("없는 ID → 404 SIMULATION_NOT_FOUND, 보낸 X-Request-Id가 헤더·본문에, 100자 초과 ID → 400")
    void notFound() throws Exception {
        Reply r = get("SIM_NONE", "REQ_P08_404");
        keep("ApiError", "not_found", r);
        assertError(r, 404, "SIMULATION_NOT_FOUND");
        assertEquals("REQ_P08_404", r.body().get("error").get("request_id").asString());
        assertEquals("simulation_id", r.body().get("error").get("field").asString());

        Reply tooLong = get("S".repeat(101));
        assertError(tooLong, 400, "VALIDATION_ERROR");
    }

    @Test
    @DisplayName("QUEUED·RUNNING → 409 RESULT_NOT_READY(examples/19 형식), 결과를 노출하지 않음")
    void notReady() throws Exception {
        insert("SIM_Q", SimulationStatus.QUEUED, 0, null, null, null, DispatchState.PENDING, null);
        insert("SIM_RUN", SimulationStatus.RUNNING, 99, SimulationStep.SAVE_RESULT, null, null, DispatchState.POLLING, "JOB_RUN");
        Reply q = get("SIM_Q");
        keep("ApiError", "not_ready", q);
        assertError(q, 409, "RESULT_NOT_READY");
        JsonNode ex19 = JSON.readTree(example("19_error_result_not_ready.json")).get("error");
        assertEquals(ex19.get("field"), q.body().get("error").get("field"));
        assertEquals(ex19.get("details"), q.body().get("error").get("details"));
        assertError(get("SIM_RUN"), 409, "RESULT_NOT_READY");
    }

    @Test
    @DisplayName("UNSUPPORTED → 422 + 저장된 원인 코드 그대로(허용 목록 4개, 기본값 없음, examples/20 형식). "
            + "원인 없음(1.3.1 이전 행)·목록 밖 → 500 SIMULATION_FAILED(O-05 기존 행)")
    void unsupported() throws Exception {
        insert("SIM_U1", SimulationStatus.UNSUPPORTED, 20, null, null, "{\"code\":\"UNSUPPORTED_MOCK_SCENARIO\"}",
                DispatchState.DONE, null);
        insert("SIM_U2", SimulationStatus.UNSUPPORTED, 0, null, null, null, DispatchState.DONE, null);
        insert("SIM_U3", SimulationStatus.UNSUPPORTED, 30, null, SimulationStep.PREDICT, "{\"code\":\"UNSUPPORTED_TARGET_WEEK\"}",
                DispatchState.DONE, "JOB_U3");
        insert("SIM_U4", SimulationStatus.UNSUPPORTED, 30, null, null, "{\"code\":\"INVALID_SCENARIO\"}",
                DispatchState.DONE, "JOB_U4");
        insert("SIM_U5", SimulationStatus.UNSUPPORTED, 30, null, null, "{\"code\":\"UNSUPPORTED_FACILITY\"}",
                DispatchState.DONE, "JOB_U5");
        Reply u1 = get("SIM_U1");
        keep("ApiError", "unsupported_cause", u1);
        assertError(u1, 422, "UNSUPPORTED_MOCK_SCENARIO");
        Reply u3 = get("SIM_U3");
        keep("ApiError", "unsupported_target_week", u3);
        assertError(u3, 422, "UNSUPPORTED_TARGET_WEEK");
        Reply u5 = get("SIM_U5");
        assertError(u5, 422, "UNSUPPORTED_FACILITY");
        JsonNode ex20 = JSON.readTree(example("20_error_unsupported_facility.json")).get("error");
        assertEquals(ex20.get("field"), u5.body().get("error").get("field"));
        assertEquals(ex20.get("details"), u5.body().get("error").get("details"));

        Reply u2 = get("SIM_U2");
        keep("ApiError", "unsupported_legacy_no_error", u2);
        assertError(u2, 500, "SIMULATION_FAILED");
        Reply u4 = get("SIM_U4");
        assertError(u4, 500, "SIMULATION_FAILED");
        // 조회는 DB를 바꾸지 않는다.
        assertEquals(SimulationStatus.UNSUPPORTED, simulations.findById("SIM_U2").orElseThrow().status());
        assertNull(simulations.findById("SIM_U2").orElseThrow().errorJson());
    }

    @Test
    @DisplayName("FAILED → 500 SIMULATION_FAILED(502/504를 섞지 않음), 저장된 원인·내부 메시지는 노출하지 않고 DB에 그대로 보존")
    void failed() throws Exception {
        String cause = "{\"code\":\"AI_TIMEOUT\",\"message\":\"internal host 10.0.0.5 timed out\",\"field\":null,"
                + "\"details\":{},\"request_id\":\"REQ_P08_ORIGINAL\"}";
        insert("SIM_X", SimulationStatus.FAILED, 55, null, SimulationStep.PREDICT, cause, DispatchState.DONE, "JOB_X");
        Reply r = get("SIM_X", "REQ_P08_500");
        keep("ApiError", "failed", r);
        assertError(r, 500, "SIMULATION_FAILED");
        assertFalse(r.raw().contains("10.0.0.5") || r.raw().contains("AI_TIMEOUT"), "no internal cause in P08 body");
        assertEquals("REQ_P08_500", r.body().get("error").get("request_id").asString());
        assertEquals(JSON.readTree(cause), JSON.readTree(simulations.findById("SIM_X").orElseThrow().errorJson()),
                "cause preserved for P07");
    }

    @Test
    @DisplayName("COMPLETED인데 결과 행이 없음(불변식 위반) → 빈·가짜 결과 없이 500 INTERNAL_ERROR")
    void completedWithoutResultRow() throws Exception {
        insert("SIM_BROKEN", SimulationStatus.COMPLETED, 100, null, null, null, DispatchState.DONE, "JOB_BROKEN");
        Reply r = get("SIM_BROKEN");
        keep("ApiError", "invariant_broken", r);
        assertError(r, 500, "INTERNAL_ERROR");
        assertTrue(results.findBySimulationId("SIM_BROKEN").isEmpty(), "nothing fabricated or stored");
    }

    // ---------------- E2E ----------------

    @Test
    @DisplayName("P06 접수 → P08 409 → worker 완료 → P08 200 = 저장된 결과 = examples/11(ID만 다름)")
    void admissionWorkerResultEndToEnd() throws Exception {
        HttpRequest post = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/simulations"))
                .header("Content-Type", "application/json").header("Idempotency-Key", "KEY_P08_E2E_0001")
                .POST(HttpRequest.BodyPublishers.ofString(example("06_simulation_request.json"), StandardCharsets.UTF_8)).build();
        HttpResponse<String> accepted = http.send(post, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(202, accepted.statusCode());
        JsonNode a = JSON.readTree(accepted.body());
        String simId = a.get("simulation_id").asString();
        String planId = a.get("plan_id").asString();
        assertTrue(a.get("result_url").asString().endsWith("/" + simId + "/result"));

        assertError(get(simId), 409, "RESULT_NOT_READY");

        try (SimulationWorker w = new SimulationWorker(
                new WorkerDependencies(simulations, plans, results, ai, resultValidator, new TransactionTemplate(transactionManager)),
                new WorkerSettings(2, Duration.ofSeconds(30), Duration.ofSeconds(2), RetryBackoff.contractDefault(), false),
                Clock.systemUTC())) {
            TickResult first = w.runOnce();
            assertEquals("DISPATCHED", String.valueOf(first.outcomeOf(simId)));
            assertError(get(simId), 409, "RESULT_NOT_READY");
            jdbc.update("UPDATE simulation SET next_attempt_at = now() - interval '1 second' WHERE simulation_id = ?", simId);
            assertEquals("COMPLETED", String.valueOf(w.runOnce().outcomeOf(simId)));
        }

        Reply r = get(simId);
        keep("SimulationResult", "e2e", r);
        assertEquals(200, r.status());
        assertEquals(JSON.readTree(results.findBySimulationId(simId).orElseThrow().publicResultJson()), r.body());
        assertEquals(JSON.readTree(example("11_simulation_result_response.json").replace("SIM_DEMO_001", simId)
                .replace("PLN_DEMO_001", planId)), r.body());
    }
}
