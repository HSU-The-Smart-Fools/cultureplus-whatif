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
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P07 실제 HTTP 시험: 앱 전체 + 일회용 PostgreSQL. 확정 규칙(examples/09·10·23)은 응답 전체를 예시와 비교하고,
 * 미확정 조합(QUEUED·단계 없는 RUNNING)은 계약으로 정해진 부분만 검사한다(단계 상태값은 단언하지 않음).
 * UNSUPPORTED(O-02)와 원인 없는 기존 UNSUPPORTED 행의 조회 시 변환(O-05)은 1.3.1 확정 규칙으로 단계까지 검사한다.
 */
@Tag("app-it")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"whatif.data-mode=MOCK", "whatif.demo-forecast-origin=2026-10-14", "whatif.worker.enabled=false"})
class SimulationStatusHttpIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> STATUS_KEYS = Set.of("simulation_id", "status", "progress", "poll_after_ms",
            "current_step", "steps", "error", "data_mode", "updated_at");
    /** examples/09·10·23의 updated_at 2026-10-14T12:00:05+09:00. */
    private static final Instant EXAMPLE_UPDATED_AT = Instant.parse("2026-10-14T03:00:05Z");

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
    private final ExecutorService pool = Executors.newSingleThreadExecutor();

    record Reply(int status, String requestIdHeader, JsonNode body, String raw) {
    }

    @BeforeEach
    void clean() {
        ai.reset();
        jdbc.execute("TRUNCATE simulation_result, simulation, plan");
    }

    @AfterEach
    void cleanAfter() throws InterruptedException {
        pool.shutdownNow();
        pool.awaitTermination(30, TimeUnit.SECONDS);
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

    private Reply get(String path, String requestId) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET();
        if (requestId != null) {
            b.header("X-Request-Id", requestId);
        }
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return new Reply(r.statusCode(), r.headers().firstValue("X-Request-Id").orElse(null), JSON.readTree(r.body()), r.body());
    }

    private Reply status(String id, String requestId) throws Exception {
        return get("/api/v1/simulations/" + id + "/status", requestId);
    }

    private Reply status(String id) throws Exception {
        return status(id, null);
    }

    private static void keep(String schema, String name, Reply reply) throws IOException {
        Path dir = Path.of(System.getProperty("whatif.it.responses"));
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(schema + "__p07_" + name + ".json"), reply.raw(), StandardCharsets.UTF_8);
    }

    private static Set<String> names(JsonNode node) {
        Set<String> s = new TreeSet<>();
        node.propertyNames().forEach(s::add);
        return s;
    }

    private static List<String> stepCodes(JsonNode body) {
        List<String> codes = new java.util.ArrayList<>();
        body.get("steps").forEach(s -> codes.add(s.get("code").asString()));
        return codes;
    }

    private static List<String> stepStatuses(JsonNode body) {
        List<String> st = new java.util.ArrayList<>();
        body.get("steps").forEach(s -> st.add(s.get("status").asString()));
        return st;
    }

    private String snapshot() {
        return jdbc.queryForObject("""
                SELECT (SELECT coalesce(md5(string_agg(p::text, '|' ORDER BY p.plan_id)), '-') FROM plan p) || '/' ||
                       (SELECT coalesce(md5(string_agg(s::text, '|' ORDER BY s.simulation_id)), '-') FROM simulation s) || '/' ||
                       (SELECT coalesce(md5(string_agg(r::text, '|' ORDER BY r.simulation_id)), '-') FROM simulation_result r)""",
                String.class);
    }

    /** CHECK 제약에 맞는 상태별 행. updated_at은 examples와 같은 시각. */
    private void insert(String id, SimulationStatus status, int progress, SimulationStep currentStep,
                        SimulationStep failedStep, String errorJson, DispatchState dispatch, String aiJobId) {
        Instant created = EXAMPLE_UPDATED_AT.minusSeconds(5);
        plans.insert(new PlanRow("PLN_" + id, 1, PlanState.SEALED, null, "[]", null, "{\"facility_id\":\"FAC_DEMO_001\"}",
                created, created));
        simulations.insert(new SimulationRow(id, "PLN_" + id, "KEY_P07_" + id, "0".repeat(64), "REQ_ORIGINAL_" + id, "{}",
                "{}", "{}", "{}", "[]", aiJobId, DataMode.MOCK, LocalDate.parse("2026-10-14"), "mock_20261014_v1",
                "mock_fixture_1.3", status, progress, currentStep, failedStep, errorJson, created, EXAMPLE_UPDATED_AT,
                created.plusSeconds(180), dispatch, 0, created, null, 2L));
    }

    private static String errorJson(String code, String message, String requestId) {
        return "{\"code\":\"" + code + "\",\"message\":\"" + message + "\",\"field\":null,\"details\":{},\"request_id\":\""
                + requestId + "\"}";
    }

    // ---------------- 확정 규칙: 예시와 응답 전체 비교 ----------------

    @Test
    @DisplayName("RUNNING·SAVE_RESULT·99 → 200 = examples/09 (steps COMPLETED·COMPLETED·RUNNING, poll 2000, error null)")
    void runningMatchesExample09() throws Exception {
        insert("SIM_DEMO_001", SimulationStatus.RUNNING, 99, SimulationStep.SAVE_RESULT, null, null, DispatchState.POLLING, "JOB_1");
        Reply r = status("SIM_DEMO_001");
        keep("SimulationStatus", "running", r);
        assertEquals(200, r.status());
        assertEquals(JSON.readTree(example("09_status_running.json")), r.body());
    }

    @Test
    @DisplayName("COMPLETED → 200 = examples/10 (progress 100, current_step null, 모두 COMPLETED, poll 0, error null)")
    void completedMatchesExample10() throws Exception {
        insert("SIM_DEMO_001", SimulationStatus.COMPLETED, 100, null, null, null, DispatchState.DONE, "JOB_1");
        Reply r = status("SIM_DEMO_001");
        keep("SimulationStatus", "completed", r);
        assertEquals(JSON.readTree(example("10_status_completed.json")), r.body());
    }

    @Test
    @DisplayName("FAILED·PREDICT·40 + AI_TIMEOUT → 200 = examples/23 (마지막 progress·원인 code·최초 request_id 보존, SKIPPED)")
    void failedMatchesExample23() throws Exception {
        insert("SIM_DEMO_001", SimulationStatus.FAILED, 40, null, SimulationStep.PREDICT,
                errorJson("AI_TIMEOUT", "서버 작업 대기시간 초과", "REQ_DEMO_001"), DispatchState.DONE, "JOB_1");
        Reply r = status("SIM_DEMO_001", "REQ_P07_QUERY");
        keep("SimulationStatus", "failed", r);
        assertEquals(JSON.readTree(example("23_status_failed.json")), r.body());
        assertEquals("REQ_P07_QUERY", r.requestIdHeader(), "this query's own request id");
        assertNotEquals(r.requestIdHeader(), r.body().get("error").get("request_id").asString(),
                "stored error keeps the original P06 request id (C3)");
    }

    @Test
    @DisplayName("FALLBACK → 200, 완료 계열 규칙(모두 COMPLETED, progress 100, poll 0, error null)")
    void fallback() throws Exception {
        insert("SIM_F", SimulationStatus.FALLBACK, 100, null, null, null, DispatchState.DONE, "JOB_F");
        Reply r = status("SIM_F");
        keep("SimulationStatus", "fallback", r);
        assertEquals("FALLBACK", r.body().get("status").asString());
        assertEquals(100, r.body().get("progress").asInt());
        assertTrue(r.body().get("current_step").isNull());
        assertEquals(List.of("COMPLETED", "COMPLETED", "COMPLETED"), stepStatuses(r.body()));
        assertEquals(0, r.body().get("poll_after_ms").asInt());
        assertTrue(r.body().get("error").isNull());
    }

    @Test
    @DisplayName("RUNNING·DISPATCH·5 / RUNNING·PREDICT·40 → 저장된 current_step·progress, 앞 COMPLETED·현재 RUNNING·뒤 PENDING")
    void runningOtherSteps() throws Exception {
        insert("SIM_D", SimulationStatus.RUNNING, 5, SimulationStep.DISPATCH, null, null, DispatchState.POLLING, "JOB_D");
        insert("SIM_P", SimulationStatus.RUNNING, 40, SimulationStep.PREDICT, null, null, DispatchState.POLLING, "JOB_P");
        Reply d = status("SIM_D");
        assertEquals("DISPATCH", d.body().get("current_step").asString());
        assertEquals(5, d.body().get("progress").asInt());
        assertEquals(List.of("RUNNING", "PENDING", "PENDING"), stepStatuses(d.body()));
        Reply p = status("SIM_P");
        keep("SimulationStatus", "running_predict", p);
        assertEquals(40, p.body().get("progress").asInt());
        assertEquals(List.of("COMPLETED", "RUNNING", "PENDING"), stepStatuses(p.body()));
        assertEquals(2000, p.body().get("poll_after_ms").asInt());
    }

    // ---------------- 미확정 조합: 계약으로 정해진 부분만 ----------------

    @Test
    @DisplayName("[미확정 포함] QUEUED → 200, 저장된 progress·current_step(null), poll 2000, error null, 단계 순서. 단계 상태값은 잠정이라 단언 안 함")
    void queued() throws Exception {
        insert("SIM_Q", SimulationStatus.QUEUED, 0, null, null, null, DispatchState.PENDING, null);
        Reply r = status("SIM_Q");
        keep("SimulationStatus", "queued", r);
        assertEquals(200, r.status());
        assertEquals(STATUS_KEYS, names(r.body()));
        assertEquals("QUEUED", r.body().get("status").asString());
        assertEquals(0, r.body().get("progress").asInt());
        assertTrue(r.body().get("current_step").isNull());
        assertEquals(2000, r.body().get("poll_after_ms").asInt());
        assertTrue(r.body().get("error").isNull());
        assertEquals(List.of("DISPATCH", "PREDICT", "SAVE_RESULT"), stepCodes(r.body()));
        assertFalse(stepStatuses(r.body()).stream().allMatch("COMPLETED"::equals), "never disguised as completed");
    }

    @Test
    @DisplayName("UNSUPPORTED → 200, 저장된 원인 error 그대로, current_step null, poll 0, 단계는 failed_step의 FAILED 모양(없으면 PREDICT)")
    void unsupported() throws Exception {
        insert("SIM_U1", SimulationStatus.UNSUPPORTED, 20, null, null,
                errorJson("UNSUPPORTED_MOCK_SCENARIO", "UNSUPPORTED_MOCK_SCENARIO", "REQ_ORIGINAL_SIM_U1"), DispatchState.DONE, null);
        insert("SIM_U3", SimulationStatus.UNSUPPORTED, 30, null, SimulationStep.PREDICT,
                errorJson("UNSUPPORTED_TARGET_WEEK", "UNSUPPORTED_TARGET_WEEK", "REQ_ORIGINAL_SIM_U3"), DispatchState.DONE, "JOB_U3");
        Reply u1 = status("SIM_U1");
        keep("SimulationStatus", "unsupported_error", u1);
        assertEquals("UNSUPPORTED", u1.body().get("status").asString());
        assertEquals(JSON.readTree(errorJson("UNSUPPORTED_MOCK_SCENARIO", "UNSUPPORTED_MOCK_SCENARIO", "REQ_ORIGINAL_SIM_U1")),
                u1.body().get("error"));
        assertEquals(20, u1.body().get("progress").asInt());
        assertEquals(0, u1.body().get("poll_after_ms").asInt());
        assertTrue(u1.body().get("current_step").isNull());
        assertEquals(List.of("COMPLETED", "FAILED", "SKIPPED"), stepStatuses(u1.body()), "no failed_step -> PREDICT");

        Reply u3 = status("SIM_U3");
        keep("SimulationStatus", "unsupported_target_week", u3);
        assertEquals("UNSUPPORTED", u3.body().get("status").asString());
        assertEquals(JSON.readTree(errorJson("UNSUPPORTED_TARGET_WEEK", "UNSUPPORTED_TARGET_WEEK", "REQ_ORIGINAL_SIM_U3")),
                u3.body().get("error"));
        assertEquals(List.of("COMPLETED", "FAILED", "SKIPPED"), stepStatuses(u3.body()));
    }

    @Test
    @DisplayName("[O-05 기존 행] error 없는(1.3.1 이전)·허용 목록 밖 원인 UNSUPPORTED 행 → 200 FAILED + AI_RESPONSE_INVALID"
            + "(request_id = 최초 요청, failed_step PREDICT = examples/23 단계 모양), DB 행은 그대로")
    void legacyUnsupportedShownAsFailed() throws Exception {
        insert("SIM_U2", SimulationStatus.UNSUPPORTED, 0, null, null, null, DispatchState.DONE, null);
        insert("SIM_U4", SimulationStatus.UNSUPPORTED, 30, null, null,
                errorJson("INVALID_SCENARIO", "INVALID_SCENARIO", "REQ_ORIGINAL_SIM_U4"), DispatchState.DONE, "JOB_U4");
        // 과거 행에 failed_step DISPATCH가 저장돼 있어도 변환 결과는 PREDICT(O-05).
        insert("SIM_U5", SimulationStatus.UNSUPPORTED, 10, null, SimulationStep.DISPATCH, null, DispatchState.DONE, "JOB_U5");
        JsonNode ex23Steps = JSON.readTree(example("23_status_failed.json")).get("steps");
        for (String id : List.of("SIM_U2", "SIM_U4", "SIM_U5")) {
            Reply r = status(id, "REQ_P07_" + id);
            keep("SimulationStatus", "unsupported_legacy_" + id, r);
            assertEquals(200, r.status(), id);
            assertEquals(STATUS_KEYS, names(r.body()), id);
            assertEquals("FAILED", r.body().get("status").asString(), id);
            assertTrue(r.body().get("current_step").isNull(), id);
            assertEquals(0, r.body().get("poll_after_ms").asInt(), id);
            assertEquals(ex23Steps, r.body().get("steps"), id);
            assertEquals(JSON.readTree(errorJson("AI_RESPONSE_INVALID", "AI_RESPONSE_INVALID", "REQ_ORIGINAL_" + id)),
                    r.body().get("error"), id);
            assertEquals("REQ_P07_" + id, r.requestIdHeader(), id);
            assertEquals(SimulationStatus.UNSUPPORTED, simulations.findById(id).orElseThrow().status(), id);
        }
        assertEquals(0, status("SIM_U2").body().get("progress").asInt());
        assertEquals(30, status("SIM_U4").body().get("progress").asInt());
        assertEquals(SimulationStep.DISPATCH, simulations.findById("SIM_U5").orElseThrow().failedStep(), "DB row not modified");
        assertTrue(simulations.findById("SIM_U5").orElseThrow().errorJson() == null);
    }

    // ---------------- error·오류 응답·읽기 전용 ----------------

    @Test
    @DisplayName("저장된 error의 계약 밖 키는 내보내지 않고, 필수 키가 빠진 error는 값을 만들지 않고 500 INTERNAL_ERROR")
    void storedErrorProjectionAndInvariant() throws Exception {
        insert("SIM_X1", SimulationStatus.FAILED, 30, null, SimulationStep.DISPATCH,
                "{\"code\":\"AI_UNAVAILABLE\",\"message\":\"AI_UNAVAILABLE\",\"field\":null,\"details\":{},"
                        + "\"request_id\":\"REQ_ORIGINAL_SIM_X1\",\"internal_trace\":\"java.net.ConnectException at 10.0.0.5\"}",
                DispatchState.DONE, null);
        Reply r = status("SIM_X1");
        assertEquals(200, r.status());
        assertEquals(Set.of("code", "message", "field", "details", "request_id"), names(r.body().get("error")));
        assertFalse(r.raw().contains("10.0.0.5"));
        assertEquals(List.of("FAILED", "SKIPPED", "SKIPPED"), stepStatuses(r.body()));

        insert("SIM_X2", SimulationStatus.FAILED, 30, null, SimulationStep.DISPATCH, "{\"code\":\"AI_UNAVAILABLE\"}",
                DispatchState.DONE, null);
        Reply broken = status("SIM_X2");
        keep("ApiError", "p07_broken_error", broken);
        assertEquals(500, broken.status());
        assertEquals("INTERNAL_ERROR", broken.body().get("error").get("code").asString());
    }

    @Test
    @DisplayName("없는 ID → 404 SIMULATION_NOT_FOUND(조회 request_id), 100자 초과 → 400")
    void notFound() throws Exception {
        Reply r = status("SIM_NONE", "REQ_P07_404");
        keep("ApiError", "p07_not_found", r);
        assertEquals(404, r.status());
        assertEquals("SIMULATION_NOT_FOUND", r.body().get("error").get("code").asString());
        assertEquals("REQ_P07_404", r.body().get("error").get("request_id").asString());
        assertEquals(400, status("S".repeat(101)).status());
    }

    @Test
    @DisplayName("여러 상태를 반복 조회해도 응답이 같고 DB(plan·simulation·simulation_result)가 바뀌지 않는다, AI 호출 0회")
    void readOnly() throws Exception {
        insert("SIM_A", SimulationStatus.RUNNING, 40, SimulationStep.PREDICT, null, null, DispatchState.POLLING, "JOB_A");
        insert("SIM_B", SimulationStatus.FAILED, 40, null, SimulationStep.PREDICT,
                errorJson("AI_TIMEOUT", "AI_TIMEOUT", "REQ_ORIGINAL_SIM_B"), DispatchState.DONE, "JOB_B");
        String before = snapshot();
        Reply a1 = status("SIM_A");
        Reply a2 = status("SIM_A");
        status("SIM_B");
        status("SIM_NONE");
        assertEquals(a1.raw(), a2.raw());
        assertEquals(before, snapshot());
        assertEquals(0, ai.validateCalls() + ai.otherCalls.size());
    }

    // ---------------- worker 진행 중 조회·E2E ----------------

    @Test
    @DisplayName("P06 → P07(QUEUED) → worker I03 → P07 → worker가 I05 직전(RUNNING·SAVE_RESULT·99)일 때 P07 → 완료 후 P07(COMPLETED) → P08 200")
    void statusWhileWorkerRuns() throws Exception {
        HttpRequest post = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/simulations"))
                .header("Content-Type", "application/json").header("Idempotency-Key", "KEY_P07_E2E_0001")
                .header("X-Request-Id", "REQ_P07_ACCEPT")
                .POST(HttpRequest.BodyPublishers.ofString(example("06_simulation_request.json"), StandardCharsets.UTF_8)).build();
        JsonNode accepted = JSON.readTree(http.send(post, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).body());
        String simId = accepted.get("simulation_id").asString();

        Reply queued = status(simId);
        keep("SimulationStatus", "e2e_queued", queued);
        assertEquals("QUEUED", queued.body().get("status").asString());
        assertEquals(accepted.get("poll_after_ms").asInt(), queued.body().get("poll_after_ms").asInt());

        CountDownLatch inI05 = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (SimulationWorker w = new SimulationWorker(
                new WorkerDependencies(simulations, plans, results, ai, resultValidator, new TransactionTemplate(transactionManager)),
                new WorkerSettings(1, Duration.ofSeconds(30), Duration.ofSeconds(2), RetryBackoff.contractDefault(), false),
                Clock.systemUTC())) {
            assertEquals("DISPATCHED", String.valueOf(w.runOnce().outcomeOf(simId)));
            Reply dispatched = status(simId);
            assertEquals("QUEUED", dispatched.body().get("status").asString(), "AI ACCEPTED = Public QUEUED");

            jdbc.update("UPDATE simulation SET next_attempt_at = now() - interval '1 second' WHERE simulation_id = ?", simId);
            ai.beforeJobResult = () -> {
                inI05.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            };
            Future<TickResult> tick = pool.submit(w::runOnce);
            assertTrue(inI05.await(20, TimeUnit.SECONDS));

            Reply saving = status(simId);
            keep("SimulationStatus", "e2e_saving", saving);
            assertEquals("RUNNING", saving.body().get("status").asString());
            assertEquals("SAVE_RESULT", saving.body().get("current_step").asString());
            assertEquals(99, saving.body().get("progress").asInt());
            assertEquals(List.of("COMPLETED", "COMPLETED", "RUNNING"), stepStatuses(saving.body()), "examples/09 shape");
            assertEquals(409, get("/api/v1/simulations/" + simId + "/result", null).status(), "no result before commit");

            release.countDown();
            assertEquals("COMPLETED", String.valueOf(tick.get(30, TimeUnit.SECONDS).outcomeOf(simId)));
        }

        Reply done = status(simId);
        keep("SimulationStatus", "e2e_completed", done);
        assertEquals("COMPLETED", done.body().get("status").asString());
        assertEquals(100, done.body().get("progress").asInt());
        assertEquals(0, done.body().get("poll_after_ms").asInt());
        assertTrue(done.body().get("error").isNull());
        assertEquals(List.of("COMPLETED", "COMPLETED", "COMPLETED"), stepStatuses(done.body()));
        assertTrue(done.body().get("updated_at").asString().endsWith("+09:00"));
        assertEquals(200, get("/api/v1/simulations/" + simId + "/result", null).status());
        assertEquals("REQ_P07_ACCEPT", simulations.findById(simId).orElseThrow().requestId());
    }
}
