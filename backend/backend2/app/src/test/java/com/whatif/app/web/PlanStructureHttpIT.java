package com.whatif.app.web;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.dto.AiDtos.Attribute;
import com.whatif.aiclient.dto.AiDtos.AttributeCandidates;
import com.whatif.common.DataMode;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.simulation.domain.plan.PlanState;
import com.whatif.simulation.persistence.PlanRow;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationRow;
import com.whatif.simulation.persistence.jdbc.JdbcPlanRepository;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P04 실제 HTTP 시험: 앱 전체 + 일회용 PostgreSQL. I01은 기본이 실제 B1 FixtureInternalAiClient(빈 후보)이고,
 * examples/05 후보·장애·잘못된 후보가 필요한 시험만 바꿔 낀다. P04 → P05 → P06 연동까지 확인한다.
 */
@Tag("app-it")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"whatif.data-mode=MOCK", "whatif.demo-forecast-origin=2026-10-14", "whatif.worker.enabled=false"})
class PlanStructureHttpIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonMapper SNAKE = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();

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
        FailingPlanRepository failingPlanRepository(JdbcPlanRepository jdbc) {
            return new FailingPlanRepository(jdbc);
        }
    }

    @LocalServerPort
    int port;
    @Autowired
    SwitchableAiClient ai;
    @Autowired
    FailingPlanRepository plans;
    @Autowired
    SimulationRepository simulations;
    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    record Reply(int status, String requestIdHeader, JsonNode body, String raw) {
    }

    @BeforeEach
    void clean() {
        ai.reset();
        plans.failNextInsert = false;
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

    private static ObjectNode json(String name) {
        return (ObjectNode) JSON.readTree(example(name));
    }

    /** examples/05의 후보(plan 필드 제외)를 I01 응답으로. */
    private static AttributeCandidates example05Candidates() {
        ObjectNode ex = json("05_structure_response.json");
        ex.remove("plan_id");
        ex.remove("plan_version");
        return SNAKE.readValue(JSON.writeValueAsString(ex), AttributeCandidates.class);
    }

    private Reply post(String path, JsonNode body, String key, String requestId) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body), StandardCharsets.UTF_8));
        if (key != null) {
            b.header("Idempotency-Key", key);
        }
        if (requestId != null) {
            b.header("X-Request-Id", requestId);
        }
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return new Reply(r.statusCode(), r.headers().firstValue("X-Request-Id").orElse(null), JSON.readTree(r.body()), r.body());
    }

    private Reply structure(JsonNode body, String requestId) throws Exception {
        return post("/api/v1/plans/structure", body, null, requestId);
    }

    private Reply structure(JsonNode body) throws Exception {
        return structure(body, null);
    }

    private static void keep(String schema, String name, Reply reply) throws IOException {
        Path dir = Path.of(System.getProperty("whatif.it.responses"));
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(schema + "__p04_" + name + ".json"), reply.raw(), StandardCharsets.UTF_8);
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

    /** examples/06에 P04 Plan을 붙인 P05·P06 요청. */
    private static ObjectNode scenarioWithPlan(String planId, String... attributes) {
        ObjectNode body = json("06_simulation_request.json");
        body.put("plan_id", planId);
        body.put("plan_version", 1);
        var arr = body.putArray("confirmed_attributes");
        for (String a : attributes) {
            arr.add(a);
        }
        return body;
    }

    // ---------------- P04 ----------------

    @Test
    @DisplayName("examples/04 + I01이 examples/05 후보 → 200 = examples/05(plan_id만 서버 발급), DRAFT Plan 저장(원문·후보·사전, scenario·sealed_at NULL)")
    void structureMatchesExample05() throws Exception {
        ai.structureOverride = req -> example05Candidates();
        Reply r = structure(json("04_structure_request.json"), "REQ_P04_EX05");
        keep("StructureResponse", "example05", r);
        assertEquals(200, r.status(), () -> "body: " + r.body());
        String planId = r.body().get("plan_id").asString();
        assertTrue(planId.matches("^PLN_[0-9A-F]{32}$"), "server-issued plan id");
        ObjectNode expected = json("05_structure_response.json");
        expected.put("plan_id", planId);
        assertEquals(expected, r.body());
        assertEquals(List.of("REQ_P04_EX05"), ai.structureRequestIds);
        assertEquals("SUGGESTED", r.body().get("attributes").get(0).get("status").asString(), "not auto-confirmed");

        PlanRow plan = plans.findById(planId).orElseThrow();
        assertEquals(PlanState.DRAFT, plan.state());
        assertEquals(1, plan.version());
        assertEquals(json("04_structure_request.json"), JSON.readTree(plan.structureInputJson()));
        assertEquals(json("05_structure_response.json").get("attributes"), JSON.readTree(plan.attributesJson()));
        assertEquals("mock_dictionary_1.2", plan.dictionaryVersion());
        assertNull(plan.scenarioJson());
        assertNull(plan.sealedAt());
        assertEquals(0, count("simulation"));
    }

    @Test
    @DisplayName("실제 B1 Fixture I01(빈 후보) → 200 attributes=[], DRAFT 저장 (빈 후보는 계약상 정상)")
    void realFixtureEmptyCandidates() throws Exception {
        Reply r = structure(json("04_structure_request.json"));
        keep("StructureResponse", "fixture", r);
        assertEquals(200, r.status());
        assertEquals("mock_dictionary_1.2", r.body().get("dictionary_version").asString());
        assertEquals(0, r.body().get("attributes").size());
        assertEquals("MOCK", r.body().get("data_mode").asString());
        assertEquals(1, r.body().get("plan_version").asInt());
        assertEquals(PlanState.DRAFT, plans.findById(r.body().get("plan_id").asString()).orElseThrow().state());
    }

    @Test
    @DisplayName("400: 필드 누락·명시적 null·모르는 키·타입 오류·정의 외 event_type·공백뿐 → VALIDATION_ERROR, I01 호출·저장 없음")
    void badRequests() throws Exception {
        ObjectNode missing = json("04_structure_request.json");
        missing.remove("description");
        Reply m = structure(missing, "REQ_P04_400");
        keep("ApiError", "missing", m);
        assertError(m, 400, "VALIDATION_ERROR");
        assertEquals("description", m.body().get("error").get("field").asString());
        assertEquals("REQ_P04_400", m.requestIdHeader());

        ObjectNode explicitNull = json("04_structure_request.json");
        explicitNull.putNull("program_name");
        assertError(structure(explicitNull), 400, "VALIDATION_ERROR");
        ObjectNode unknown = json("04_structure_request.json");
        unknown.put("plan_id", "PLN_X");
        assertError(structure(unknown), 400, "VALIDATION_ERROR");
        ObjectNode wrongType = json("04_structure_request.json");
        wrongType.put("description", 123);
        assertError(structure(wrongType), 400, "VALIDATION_ERROR");
        ObjectNode badEnum = json("04_structure_request.json");
        badEnum.put("event_type", "CONCERT");
        assertError(structure(badEnum), 400, "VALIDATION_ERROR");
        ObjectNode blank = json("04_structure_request.json");
        blank.put("program_name", "   ");
        assertError(structure(blank), 400, "VALIDATION_ERROR");

        assertTrue(ai.structureRequests.isEmpty());
        assertEquals(0, count("plan"));
    }

    @Test
    @DisplayName("I01 장애 502·timeout 504·잘못된 후보(근거 없음·자동 확정) 502 AI_RESPONSE_INVALID, DB 저장 실패 500 → 성공 위장·저장 없음")
    void failures() throws Exception {
        ai.structureOverride = req -> {
            throw new AiClientException(ApiErrorCode.AI_UNAVAILABLE, null, false, "connect 10.0.0.5", null);
        };
        Reply u = structure(json("04_structure_request.json"));
        keep("ApiError", "ai_unavailable", u);
        assertError(u, 502, "AI_UNAVAILABLE");
        assertTrue(!u.raw().contains("10.0.0.5"));
        ai.structureOverride = req -> {
            throw new AiClientException(ApiErrorCode.AI_TIMEOUT, null, true, "read timeout", null);
        };
        assertError(structure(json("04_structure_request.json")), 504, "AI_TIMEOUT");

        ai.structureOverride = req -> new AttributeCandidates("mock_dictionary_1.2",
                List.of(new Attribute("ATTR_X", "GENRE", "체험", "체험형", "description", "SUGGESTED")), DataMode.MOCK);
        Reply noEvidence = structure(json("04_structure_request.json"));
        keep("ApiError", "invalid_candidate", noEvidence);
        assertError(noEvidence, 502, "AI_RESPONSE_INVALID");
        ai.structureOverride = req -> new AttributeCandidates("mock_dictionary_1.2",
                List.of(new Attribute("ATTR_X", "GENRE", "미디어아트", "미디어아트", "description", "CONFIRMED")), DataMode.MOCK);
        assertError(structure(json("04_structure_request.json")), 502, "AI_RESPONSE_INVALID");
        assertEquals(0, count("plan"));

        ai.structureOverride = req -> example05Candidates();
        plans.failNextInsert = true;
        assertError(structure(json("04_structure_request.json")), 500, "INTERNAL_ERROR");
        assertEquals(0, count("plan"));
    }

    // ---------------- P04 → P05 → P06 ----------------

    @Test
    @DisplayName("P04 → P05(plan·확정 속성) → P06 202 → DRAFT가 SEALED로(원문·후보·사전 보존), 확정 속성 객체가 I02·I03으로, 같은 Plan 다른 key 409")
    void structureThenValidateThenAdmit() throws Exception {
        ai.structureOverride = req -> example05Candidates();
        String planId = structure(json("04_structure_request.json")).body().get("plan_id").asString();

        Reply validate = post("/api/v1/simulations/validate", scenarioWithPlan(planId, "ATTR_DEMO_001"), null, null);
        assertEquals(200, validate.status(), () -> "body: " + validate.body());
        assertTrue(validate.body().get("valid").asBoolean());
        Attribute sentToI02 = ai.validateRequests.get(0).confirmedAttributes().get(0);
        assertEquals(example05Candidates().attributes().get(0), sentToI02, "resolved candidate object, unchanged");
        assertEquals(PlanState.DRAFT, plans.findById(planId).orElseThrow().state(), "P05 does not seal");

        Reply admit = post("/api/v1/simulations", scenarioWithPlan(planId, "ATTR_DEMO_001"), "KEY_P04_FLOW_001", null);
        assertEquals(202, admit.status(), () -> "body: " + admit.body());
        assertEquals(planId, admit.body().get("plan_id").asString());

        PlanRow sealed = plans.findById(planId).orElseThrow();
        assertEquals(PlanState.SEALED, sealed.state());
        assertEquals(json("04_structure_request.json"), JSON.readTree(sealed.structureInputJson()));
        assertEquals(json("05_structure_response.json").get("attributes"), JSON.readTree(sealed.attributesJson()));
        assertEquals("mock_dictionary_1.2", sealed.dictionaryVersion());
        assertEquals("ATTR_DEMO_001", JSON.readTree(sealed.scenarioJson()).get("confirmed_attributes").get(0).asString());
        SimulationRow sim = simulations.findById(admit.body().get("simulation_id").asString()).orElseThrow();
        assertEquals(json("05_structure_response.json").get("attributes"),
                JSON.readTree(sim.aiRequestJson()).get("confirmed_attributes"), "I03 payload carries the resolved objects");

        Reply reuse = post("/api/v1/simulations", scenarioWithPlan(planId, "ATTR_DEMO_001"), "KEY_P04_FLOW_002", null);
        assertError(reuse, 409, "PLAN_ALREADY_USED");
        Reply replay = post("/api/v1/simulations", scenarioWithPlan(planId, "ATTR_DEMO_001"), "KEY_P04_FLOW_001", null);
        assertEquals(202, replay.status());
        assertEquals(admit.body(), replay.body());
        assertEquals(1, count("simulation"));
    }

    @Test
    @DisplayName("P04가 정규화해 저장한 원문(양끝 공백·CRLF 정리)은 같은 원문을 보낸 P06과 충돌하지 않고, 설명을 바꾸면 409 PLAN_CONTENT_CONFLICT(DRAFT 유지)")
    void normalizedOriginalAndContentConflict() throws Exception {
        ObjectNode raw = json("04_structure_request.json");
        raw.put("program_name", "  주말 미디어아트 특별전  ");
        raw.put("description", "주말 오후 실내에서 진행하는 미디어아트 전시\r\n");
        String planId = structure(raw).body().get("plan_id").asString();
        assertEquals(json("04_structure_request.json"), JSON.readTree(plans.findById(planId).orElseThrow().structureInputJson()),
                "stored trimmed/LF-normalised");

        ObjectNode changed = scenarioWithPlan(planId);
        changed.put("description", "주말 오후 실외에서 진행하는 미디어아트 전시");
        Reply conflict = post("/api/v1/simulations", changed, "KEY_P04_CONFLICT", null);
        keep("ApiError", "content_conflict", conflict);
        assertError(conflict, 409, "PLAN_CONTENT_CONFLICT");
        assertEquals(PlanState.DRAFT, plans.findById(planId).orElseThrow().state());

        ObjectNode sameRaw = scenarioWithPlan(planId);
        sameRaw.put("program_name", "  주말 미디어아트 특별전  ");
        assertEquals(202, post("/api/v1/simulations", sameRaw, "KEY_P04_SAME_RAW", null).status());
    }

    @Test
    @DisplayName("후보를 자동 확정하지 않는다: P04 후 확정 속성 없이 P06 → Scenario·I03 요청의 confirmed_attributes = [], 후보는 Plan에 보존")
    void candidatesNotAutoConfirmed() throws Exception {
        ai.structureOverride = req -> example05Candidates();
        String planId = structure(json("04_structure_request.json")).body().get("plan_id").asString();
        Reply admit = post("/api/v1/simulations", scenarioWithPlan(planId), "KEY_P04_NOAUTO_1", null);
        assertEquals(202, admit.status(), () -> "body: " + admit.body());
        PlanRow sealed = plans.findById(planId).orElseThrow();
        assertEquals(0, JSON.readTree(sealed.scenarioJson()).get("confirmed_attributes").size());
        assertEquals(1, JSON.readTree(sealed.attributesJson()).size(), "candidate kept as SUGGESTED history");
        SimulationRow sim = simulations.findById(admit.body().get("simulation_id").asString()).orElseThrow();
        assertEquals(0, JSON.readTree(sim.aiRequestJson()).get("confirmed_attributes").size());
    }

    @Test
    @DisplayName("P04를 생략한 직접 실행은 그대로: P06 202, 새 SEALED Plan(원문·사전 NULL, 후보 [])")
    void directPathUnchanged() throws Exception {
        Reply admit = post("/api/v1/simulations", json("06_simulation_request.json"), "KEY_P04_DIRECT_1", null);
        assertEquals(202, admit.status());
        PlanRow plan = plans.findById(admit.body().get("plan_id").asString()).orElseThrow();
        assertEquals(PlanState.SEALED, plan.state());
        assertNull(plan.structureInputJson());
        assertNull(plan.dictionaryVersion());
        assertEquals("[]", plan.attributesJson().replace(" ", ""));
        assertTrue(ai.structureRequests.isEmpty());
    }
}
