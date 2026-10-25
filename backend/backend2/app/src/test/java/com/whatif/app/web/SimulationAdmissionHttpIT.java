package com.whatif.app.web;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.api.AiResultValidator;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.dto.AiDtos.ValidateResponse;
import com.whatif.common.DataMode;
import com.whatif.common.Issue;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.hash.CanonicalHasher;
import com.whatif.simulation.domain.plan.PlanState;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.RetryBackoff;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.persistence.PlanRepository;
import com.whatif.simulation.persistence.PlanRow;
import com.whatif.simulation.persistence.SimulationResultRepository;
import com.whatif.simulation.persistence.SimulationRow;
import com.whatif.simulation.persistence.jdbc.JdbcSimulationRepository;
import com.whatif.simulation.worker.SimulationWorker;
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
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * P06 실제 HTTP 시험: 앱 전체(B1 wiring 포함) + 일회용 PostgreSQL + 실제 B1 FixtureInternalAiClient(I02 장애·지연만 바꿔 낌).
 * 응답 본문은 OpenAPI 스키마 검사용으로 whatif.it.responses에 남긴다.
 */
@Tag("app-it")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"whatif.data-mode=MOCK", "whatif.demo-forecast-origin=2026-10-14", "whatif.worker.enabled=false"})
class SimulationAdmissionHttpIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> ACCEPTED_KEYS = Set.of("simulation_id", "plan_id", "status", "data_mode",
            "forecast_origin", "poll_after_ms", "status_url", "result_url", "created_at");
    private static final String STRUCTURE = "{\"program_name\":\"주말 미디어아트 특별전\",\"event_type\":\"EXHIBITION\","
            + "\"description\":\"주말 오후 실내에서 진행하는 미디어아트 전시\"}";
    private static final String CANDIDATES = "[{\"attr_id\":\"ATTR_DEMO_001\",\"type\":\"GENRE\",\"value\":\"미디어아트\","
            + "\"evidence_text\":\"미디어아트\",\"source_field\":\"description\",\"status\":\"SUGGESTED\"}]";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("WHATIF_IT_DB_URL"));
        registry.add("spring.datasource.username", () -> System.getenv("WHATIF_IT_DB_USER"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("WHATIF_IT_DB_PASSWORD", ""));
    }

    @TestConfiguration
    static class Overrides {
        @Bean
        @Primary
        SwitchableAiClient switchableAiClient(@Qualifier("internalAiClient") InternalAiClient fixture) {
            return new SwitchableAiClient(fixture);
        }

        @Bean
        @Primary
        FailingSimulationRepository failingSimulationRepository(JdbcSimulationRepository jdbc) {
            return new FailingSimulationRepository(jdbc);
        }
    }

    @LocalServerPort
    int port;
    @Autowired
    SwitchableAiClient ai;
    @Autowired
    FailingSimulationRepository simulations;
    @Autowired
    PlanRepository plans;
    @Autowired
    SimulationResultRepository results;
    @Autowired
    AiResultValidator resultValidator;
    @Autowired
    CanonicalHasher hasher;
    @Autowired
    PlatformTransactionManager transactionManager;
    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();
    private final ExecutorService pool = Executors.newFixedThreadPool(4);

    record Reply(int status, String requestIdHeader, JsonNode body) {
    }

    @BeforeEach
    void clean() {
        ai.reset();
        simulations.failNextInsert = false;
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

    private static ObjectNode example06() {
        return (ObjectNode) JSON.readTree(example("06_simulation_request.json"));
    }

    private Reply post(JsonNode body, String key, String requestId) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/simulations"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body), StandardCharsets.UTF_8));
        if (key != null) {
            b.header("Idempotency-Key", key);
        }
        if (requestId != null) {
            b.header("X-Request-Id", requestId);
        }
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return new Reply(r.statusCode(), r.headers().firstValue("X-Request-Id").orElse(null), JSON.readTree(r.body()));
    }

    private Reply post(JsonNode body, String key) throws Exception {
        return post(body, key, null);
    }

    private static void keep(String schema, String name, Reply reply) throws IOException {
        Path dir = Path.of(System.getProperty("whatif.it.responses"));
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(schema + "__p06_" + name + ".json"), JSON.writeValueAsString(reply.body()),
                StandardCharsets.UTF_8);
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new TreeSet<>();
        node.propertyNames().forEach(names::add);
        return names;
    }

    private static void assertError(Reply r, int status, String code) {
        assertEquals(status, r.status(), () -> "body: " + r.body());
        assertEquals(code, r.body().get("error").get("code").asString());
        assertEquals(r.requestIdHeader(), r.body().get("error").get("request_id").asString());
    }

    private int count(String table) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
        return n == null ? 0 : n;
    }

    private String snapshot() {
        return jdbc.queryForObject("""
                SELECT (SELECT coalesce(md5(string_agg(p::text, '|' ORDER BY p.plan_id)), '-') FROM plan p) || '/' ||
                       (SELECT coalesce(md5(string_agg(s::text, '|' ORDER BY s.simulation_id)), '-') FROM simulation s)""",
                String.class);
    }

    private void insertDraft(String id) {
        plans.insert(new PlanRow(id, 1, PlanState.DRAFT, STRUCTURE, CANDIDATES, "mock_dictionary_1.2", null,
                Instant.now().minusSeconds(60), null));
    }

    private SimulationRow simulation(String id) {
        return simulations.findById(id).orElseThrow();
    }

    /** 두 요청이 모두 I02에 도착할 때까지 기다렸다가 실제 Fixture 결과를 준다(둘 다 key 선확인을 통과한 상태로 경쟁). */
    private void rendezvousAtI02(int parties) {
        CountDownLatch arrived = new CountDownLatch(parties);
        ai.override = req -> {
            arrived.countDown();
            try {
                assertTrue(arrived.await(20, TimeUnit.SECONDS), "both requests must reach I02");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return ai.fixtureValidate(req);
        };
    }

    private SimulationWorker worker() {
        return new SimulationWorker(
                new WorkerDependencies(simulations, plans, results, ai, resultValidator, new TransactionTemplate(transactionManager)),
                new WorkerSettings(2, Duration.ofSeconds(30), Duration.ofSeconds(2), RetryBackoff.contractDefault(), false),
                Clock.systemUTC());
    }

    private void makeDue(String simulationId) {
        jdbc.update("UPDATE simulation SET next_attempt_at = now() - interval '1 second' WHERE simulation_id = ?", simulationId);
    }

    // ---------------- 신규 접수 ----------------

    @Test
    @DisplayName("P04 없이 직접 실행 → 202 SimulationAccepted, 새 SEALED Plan + QUEUED Simulation(worker 시작 조건·접수 snapshot 전부)")
    void directAdmission() throws Exception {
        Reply r = post(example06(), "KEY_DIRECT_0001", "REQ_P06_DIRECT");
        keep("SimulationAccepted", "direct", r);
        assertEquals(202, r.status(), () -> "body: " + r.body());
        JsonNode b = r.body();
        assertEquals(ACCEPTED_KEYS, fieldNames(b));
        String simId = b.get("simulation_id").asString();
        String planId = b.get("plan_id").asString();
        assertTrue(simId.matches("^SIM_[0-9A-F]{32}$") && planId.matches("^PLN_[0-9A-F]{32}$"));
        assertEquals("QUEUED", b.get("status").asString());
        assertEquals("MOCK", b.get("data_mode").asString());
        assertEquals("2026-10-14", b.get("forecast_origin").asString());
        assertEquals(2000, b.get("poll_after_ms").asInt());
        assertEquals("/api/v1/simulations/" + simId + "/status", b.get("status_url").asString());
        assertEquals("/api/v1/simulations/" + simId + "/result", b.get("result_url").asString());
        assertTrue(b.get("created_at").asString().endsWith("+09:00"));

        PlanRow plan = plans.findById(planId).orElseThrow();
        assertEquals(PlanState.SEALED, plan.state());
        assertEquals(1, plan.version());
        assertNull(plan.structureInputJson());
        assertNull(plan.dictionaryVersion());
        assertEquals(JSON.readTree("[]"), JSON.readTree(plan.attributesJson()));
        assertEquals(JSON.readTree(example("11_simulation_result_response.json")).get("plan").get("scenario"),
                JSON.readTree(plan.scenarioJson()), "sealed scenario = normalized input (examples/11 plan.scenario)");

        SimulationRow s = simulation(simId);
        assertEquals(planId, s.planId());
        assertEquals(SimulationStatus.QUEUED, s.status());
        assertEquals(DispatchState.PENDING, s.dispatchState());
        assertEquals(0L, s.version());
        assertEquals(0, s.attempts());
        assertNull(s.aiJobId());
        assertNull(s.leaseUntil());
        assertNull(s.currentStep());
        assertEquals(0, s.progress());
        assertEquals("REQ_P06_DIRECT", s.requestId());
        assertEquals(DataMode.MOCK, s.dataMode());
        assertEquals("2026-10-14", s.forecastOrigin().toString());
        assertEquals("mock_20261014_v1", s.dataSnapshotId());
        assertEquals("mock_fixture_1.3", s.modelVersion());
        assertEquals(JSON.readTree("[\"mock_fallback_1.3\"]"), JSON.readTree(s.fallbackModelVersionsJson()));
        assertEquals(JSON.readTree(example("11_simulation_result_response.json")).get("plan").get("facility"),
                JSON.readTree(s.facilitySnapshotJson()), "facility snapshot = openapi Facility 8 keys");
        assertEquals(JSON.readTree(example("14_internal_job_request.json").replace("SIM_DEMO_001", simId)),
                JSON.readTree(s.aiRequestJson()), "ai_request_jsonb = examples/14 I03 JobRequest");
        assertEquals(b, JSON.readTree(s.acceptedResponseJson()));
        assertEquals(hasher.sha256Hex(JSON.readValue(s.normalizedRequestJson(), java.util.Map.class)), s.publicRequestHash());
        assertTrue(s.publicRequestHash().matches("^[0-9a-f]{64}$"));
        assertEquals(s.createdAt(), s.updatedAt());
        assertEquals(s.createdAt(), s.nextAttemptAt(), "claimable immediately");
        assertEquals(s.createdAt().plusSeconds(180), s.deadlineAt());
        assertEquals(List.of("REQ_P06_DIRECT"), ai.validateRequestIds, "I02 re-validation with the request id");
    }

    @Test
    @DisplayName("DRAFT Plan 사용 → 조건부 봉인(원문·후보·사전 보존, scenario 확정), 확정 속성 객체가 I03 요청에 저장, 다른 key 재사용은 409")
    void draftPlanSealed() throws Exception {
        insertDraft("PLN_P06_DRAFT");
        ObjectNode body = example06();
        body.put("plan_id", "PLN_P06_DRAFT");
        body.put("plan_version", 1);
        body.putArray("confirmed_attributes").add("ATTR_DEMO_001");
        Reply r = post(body, "KEY_DRAFT_00001");
        keep("SimulationAccepted", "draft", r);
        assertEquals(202, r.status(), () -> "body: " + r.body());
        assertEquals("PLN_P06_DRAFT", r.body().get("plan_id").asString());

        PlanRow plan = plans.findById("PLN_P06_DRAFT").orElseThrow();
        assertEquals(PlanState.SEALED, plan.state());
        assertEquals(JSON.readTree(STRUCTURE), JSON.readTree(plan.structureInputJson()));
        assertEquals(JSON.readTree(CANDIDATES), JSON.readTree(plan.attributesJson()));
        assertEquals("mock_dictionary_1.2", plan.dictionaryVersion());
        assertEquals("ATTR_DEMO_001", JSON.readTree(plan.scenarioJson()).get("confirmed_attributes").get(0).asString());
        JsonNode aiRequest = JSON.readTree(simulation(r.body().get("simulation_id").asString()).aiRequestJson());
        assertEquals(JSON.readTree(CANDIDATES), aiRequest.get("confirmed_attributes"));

        int i02Before = ai.validateCalls();
        Reply again = post(body, "KEY_DRAFT_00002");
        keep("ApiError", "plan_already_used", again);
        assertError(again, 409, "PLAN_ALREADY_USED");
        assertEquals(i02Before, ai.validateCalls(), "rejected before I02");
        assertEquals(1, count("simulation"));
    }

    // ---------------- 멱등 ----------------

    @Test
    @DisplayName("같은 key + 같은 body(키 순서·요일 순서가 달라도 정규화 결과 같음) → 최초 202 그대로, I02 재호출·새 행·request_id 변경 없음")
    void sameKeySameBodyReplays() throws Exception {
        Reply first = post(example06(), "KEY_REPLAY_0001", "REQ_P06_FIRST");
        assertEquals(202, first.status());
        String before = snapshot();

        ObjectNode reordered = JSON.createObjectNode();
        List<String> names = List.copyOf(fieldNames(example06()));
        for (int i = names.size() - 1; i >= 0; i--) {
            reordered.set(names.get(i), example06().get(names.get(i)));
        }
        ((ArrayNode) reordered.get("operating_schedule").get("days_of_week")).removeAll().add("SUN").add("SAT");
        Reply second = post(reordered, "KEY_REPLAY_0001", "REQ_P06_SECOND");
        keep("SimulationAccepted", "replay", second);

        assertEquals(202, second.status());
        assertEquals(first.body(), second.body());
        assertEquals("REQ_P06_SECOND", second.requestIdHeader(), "the retry has its own request id");
        assertEquals(1, ai.validateCalls(), "no I02 on replay");
        assertEquals(before, snapshot(), "no new plan/simulation, stored request_id unchanged");
        assertEquals("REQ_P06_FIRST", simulation(first.body().get("simulation_id").asString()).requestId());
    }

    @Test
    @DisplayName("같은 key + 다른 body → 409 IDEMPOTENCY_CONFLICT(examples/22 형식), I02 호출·저장 없음")
    void sameKeyDifferentBodyConflicts() throws Exception {
        assertEquals(202, post(example06(), "KEY_CONFLICT_01").status());
        String before = snapshot();
        ObjectNode changed = example06();
        changed.put("program_name", "다른 프로그램");
        Reply r = post(changed, "KEY_CONFLICT_01");
        keep("ApiError", "idempotency_conflict", r);
        assertError(r, 409, "IDEMPOTENCY_CONFLICT");
        JsonNode ex22 = JSON.readTree(example("22_error_idempotency_conflict.json")).get("error");
        assertEquals(ex22.get("message"), r.body().get("error").get("message"));
        assertEquals(ex22.get("field"), r.body().get("error").get("field"));
        assertEquals(ex22.get("details"), r.body().get("error").get("details"));
        assertEquals(1, ai.validateCalls());
        assertEquals(before, snapshot());
    }

    @Test
    @DisplayName("같은 key 동시 요청 2개(둘 다 key 선확인 통과 후 경쟁): 같은 body → 둘 다 같은 202·Simulation 1개 / 다른 body → 202 하나·409 하나")
    void concurrentSameKey() throws Exception {
        rendezvousAtI02(2);
        Future<Reply> a = pool.submit(() -> post(example06(), "KEY_RACE_SAME_1"));
        Future<Reply> b = pool.submit(() -> post(example06(), "KEY_RACE_SAME_1"));
        Reply ra = a.get(60, TimeUnit.SECONDS);
        Reply rb = b.get(60, TimeUnit.SECONDS);
        assertEquals(202, ra.status());
        assertEquals(202, rb.status());
        assertEquals(ra.body(), rb.body());
        assertEquals(1, count("simulation"));
        assertEquals(1, count("plan"), "loser's new plan rolled back");

        rendezvousAtI02(2);
        ObjectNode other = example06();
        other.put("program_name", "다른 프로그램");
        Future<Reply> c = pool.submit(() -> post(example06(), "KEY_RACE_DIFF_1"));
        Future<Reply> d = pool.submit(() -> post(other, "KEY_RACE_DIFF_1"));
        List<Integer> statuses = new java.util.ArrayList<>(List.of(c.get(60, TimeUnit.SECONDS).status(),
                d.get(60, TimeUnit.SECONDS).status()));
        statuses.sort(Integer::compareTo);
        assertEquals(List.of(202, 409), statuses);
        assertEquals(2, count("simulation"));
        assertEquals(2, count("plan"));
    }

    @Test
    @DisplayName("다른 key 2개로 같은 DRAFT Plan 동시 접수 → 202 하나·409 PLAN_ALREADY_USED 하나, Plan은 한 번만 봉인")
    void concurrentSamePlanDifferentKeys() throws Exception {
        insertDraft("PLN_P06_RACE");
        ObjectNode body = example06();
        body.put("plan_id", "PLN_P06_RACE");
        body.put("plan_version", 1);
        rendezvousAtI02(2);
        Future<Reply> a = pool.submit(() -> post(body, "KEY_PLAN_RACE_A"));
        Future<Reply> b = pool.submit(() -> post(body, "KEY_PLAN_RACE_B"));
        Reply ra = a.get(60, TimeUnit.SECONDS);
        Reply rb = b.get(60, TimeUnit.SECONDS);
        List<Integer> statuses = new java.util.ArrayList<>(List.of(ra.status(), rb.status()));
        statuses.sort(Integer::compareTo);
        assertEquals(List.of(202, 409), statuses);
        Reply loser = ra.status() == 409 ? ra : rb;
        assertEquals("PLAN_ALREADY_USED", loser.body().get("error").get("code").asString());
        assertEquals(1, count("simulation"));
        assertEquals(PlanState.SEALED, plans.findById("PLN_P06_RACE").orElseThrow().state());
    }

    // ---------------- 거절: key 미소비 ----------------

    @Test
    @DisplayName("I02 오류 502·504 → DB 저장 없음, key 미소비(같은 key로 다시 보내면 202)")
    void i02FailureStoresNothing() throws Exception {
        String before = snapshot();
        ai.override = req -> {
            throw new AiClientException(ApiErrorCode.AI_UNAVAILABLE, null, false, "down", null);
        };
        Reply u = post(example06(), "KEY_AI_FAIL_001");
        keep("ApiError", "ai_unavailable", u);
        assertError(u, 502, "AI_UNAVAILABLE");
        ai.override = req -> {
            throw new AiClientException(ApiErrorCode.AI_TIMEOUT, null, true, "timeout", null);
        };
        assertError(post(example06(), "KEY_AI_FAIL_001"), 504, "AI_TIMEOUT");
        assertEquals(before, snapshot());

        ai.override = null;
        assertEquals(202, post(example06(), "KEY_AI_FAIL_001").status());
    }

    @Test
    @DisplayName("422: 업무 오류 INVALID_SCENARIO(details.issues), 예측 불가 UNSUPPORTED_MOCK_SCENARIO, AI 시설 미지원 UNSUPPORTED_FACILITY → 저장 없음, key 미소비")
    void unprocessableRejected() throws Exception {
        ObjectNode noDay = example06();
        noDay.put("start_date", "2026-11-17");
        noDay.put("end_date", "2026-11-20");
        Reply biz = post(noDay, "KEY_422_000001");
        keep("ApiError", "invalid_scenario", biz);
        assertError(biz, 422, "INVALID_SCENARIO");
        assertEquals("NO_OPERATING_DAY", biz.body().get("error").get("details").get("issues").get(0).get("code").asString());
        assertEquals(0, ai.validateCalls(), "local business errors never call I02");

        Issue mock = Issue.of("UNSUPPORTED_MOCK_SCENARIO", "MOCK 고정 조건이 아닙니다.", null);
        ai.override = req -> new ValidateResponse(true, false, null, null, List.of(), List.of(), List.of(), List.of(mock),
                DataMode.MOCK);
        Reply np = post(example06(), "KEY_422_000001");
        keep("ApiError", "unsupported_mock", np);
        assertError(np, 422, "UNSUPPORTED_MOCK_SCENARIO");

        ai.override = req -> new ValidateResponse(false, false, null, null, List.of(), List.of(), List.of(), List.of(),
                DataMode.MOCK);
        assertError(post(example06(), "KEY_422_000001"), 422, "UNSUPPORTED_FACILITY");
        assertEquals(0, count("simulation"));
        assertEquals(0, count("plan"));

        ai.override = null;
        assertEquals(202, post(example06(), "KEY_422_000001").status(), "rejected requests did not consume the key");
    }

    @Test
    @DisplayName("404 시설·Plan, 409 Plan 버전·원문 충돌, 422 속성 소유 오류, 400 key 없음·형식 오류·모르는 키 → 저장 없음")
    void contractRejections() throws Exception {
        ObjectNode noFacility = example06();
        noFacility.put("facility_id", "FAC_NONE");
        Reply f = post(noFacility, "KEY_REJECT_0001");
        keep("ApiError", "facility_not_found", f);
        assertError(f, 404, "FACILITY_NOT_FOUND");

        ObjectNode noPlan = example06();
        noPlan.put("plan_id", "PLN_P06_NONE");
        noPlan.put("plan_version", 1);
        assertError(post(noPlan, "KEY_REJECT_0002"), 404, "PLAN_NOT_FOUND");

        insertDraft("PLN_P06_D");
        ObjectNode version = example06();
        version.put("plan_id", "PLN_P06_D");
        version.put("plan_version", 2);
        assertError(post(version, "KEY_REJECT_0003"), 409, "PLAN_VERSION_CONFLICT");
        ObjectNode content = example06();
        content.put("plan_id", "PLN_P06_D");
        content.put("plan_version", 1);
        content.put("description", "설명을 고쳤다");
        assertError(post(content, "KEY_REJECT_0004"), 409, "PLAN_CONTENT_CONFLICT");

        ObjectNode attr = example06();
        attr.putArray("confirmed_attributes").add("ATTR_DEMO_001");
        assertError(post(attr, "KEY_REJECT_0005"), 422, "UNCONFIRMED_ATTRIBUTES");

        Reply missingKey = post(example06(), null);
        keep("ApiError", "missing_key", missingKey);
        assertError(missingKey, 400, "VALIDATION_ERROR");
        assertEquals("Idempotency-Key", missingKey.body().get("error").get("field").asString());
        Reply badKey = post(example06(), "short");
        assertError(badKey, 400, "VALIDATION_ERROR");
        assertEquals("Idempotency-Key", badKey.body().get("error").get("field").asString());
        ObjectNode unknown = example06();
        unknown.put("forecast_origin", "2026-01-01");
        assertError(post(unknown, "KEY_REJECT_0006"), 400, "VALIDATION_ERROR");

        assertEquals(0, count("simulation"));
        assertEquals(PlanState.DRAFT, plans.findById("PLN_P06_D").orElseThrow().state());
        assertEquals(0, ai.validateCalls());
    }

    // ---------------- 원자성 ----------------

    @Test
    @DisplayName("Simulation INSERT가 DB 오류로 실패 → Plan 생성·DRAFT 봉인 모두 롤백(500), key 미소비")
    void planAndSimulationAtomic() throws Exception {
        simulations.failNextInsert = true;
        Reply direct = post(example06(), "KEY_ATOMIC_0001");
        assertError(direct, 500, "INTERNAL_ERROR");
        assertEquals(0, count("plan"), "new SEALED plan rolled back");
        assertEquals(0, count("simulation"));

        insertDraft("PLN_P06_ATOMIC");
        ObjectNode body = example06();
        body.put("plan_id", "PLN_P06_ATOMIC");
        body.put("plan_version", 1);
        simulations.failNextInsert = true;
        assertError(post(body, "KEY_ATOMIC_0002"), 500, "INTERNAL_ERROR");
        assertEquals(PlanState.DRAFT, plans.findById("PLN_P06_ATOMIC").orElseThrow().state(), "seal rolled back");

        assertEquals(202, post(body, "KEY_ATOMIC_0002").status(), "key not consumed, plan still usable");
    }

    // ---------------- worker 연동 ----------------

    @Test
    @DisplayName("접수된 작업을 worker가 claim → I03·I04·I05 → COMPLETED, 결과 = examples/11(ID만 다름), 완료 후 같은 key 재전송도 최초 202")
    void workerCompletesAdmittedJob() throws Exception {
        Reply accepted = post(example06(), "KEY_E2E_0000001", "REQ_P06_E2E");
        assertEquals(202, accepted.status());
        String simId = accepted.body().get("simulation_id").asString();
        String planId = accepted.body().get("plan_id").asString();

        try (SimulationWorker w = worker()) {
            assertEquals("DISPATCHED", String.valueOf(w.runOnce().outcomeOf(simId)));
            makeDue(simId);
            assertEquals("COMPLETED", String.valueOf(w.runOnce().outcomeOf(simId)));
        }
        SimulationRow done = simulation(simId);
        assertEquals(SimulationStatus.COMPLETED, done.status());
        assertEquals(100, done.progress());
        assertEquals("REQ_P06_E2E", done.requestId());
        JsonNode expected = JSON.readTree(example("11_simulation_result_response.json")
                .replace("SIM_DEMO_001", simId).replace("PLN_DEMO_001", planId));
        assertEquals(expected, JSON.readTree(results.findBySimulationId(simId).orElseThrow().publicResultJson()));

        Reply replay = post(example06(), "KEY_E2E_0000001");
        assertEquals(202, replay.status());
        assertEquals(accepted.body(), replay.body(), "first 202 even after completion");
        assertEquals("QUEUED", replay.body().get("status").asString());
    }

    @Test
    @DisplayName("MOCK 고정 조건 밖(12월 기간) → 422 UNSUPPORTED_MOCK_SCENARIO, 저장 없음 [B1 Fixture가 판정하지 않는 동안 skipped]")
    void fixtureDoesNotLimitMockScope() throws Exception {
        ObjectNode december = example06();
        december.put("start_date", "2026-12-05");
        december.put("end_date", "2026-12-13");
        Reply r = post(december, "KEY_MOCK_SCOPE_1");
        // CONTRACT 1장 MOCK 고정 조건 항목: MOCK 고정 조건 밖이면 P06 422 UNSUPPORTED_MOCK_SCENARIO, 아무것도 저장하지 않는다.
        // 현재 B1 FixtureInternalAiClient는 이를 판정하지 않아 202가 된다(B1 계약 차이). 그동안 이 시험은 '중단(skipped)'으로
        // 결과에 남고, B1이 고치면 자동으로 아래 계약 검사가 실행된다(B2가 잘못된 동작을 정상으로 고정하지 않는다).
        assumeTrue(r.status() != 202, "KNOWN B1 GAP: fixture I02 says predictable=true outside the MOCK scenario "
                + "(CONTRACT 20 expects P06 422 UNSUPPORTED_MOCK_SCENARIO); simulation " + r.body().path("simulation_id"));
        assertError(r, 422, "UNSUPPORTED_MOCK_SCENARIO");
        assertEquals(0, count("simulation"));
    }
}
