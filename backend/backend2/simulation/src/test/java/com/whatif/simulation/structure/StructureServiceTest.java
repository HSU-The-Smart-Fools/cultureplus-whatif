package com.whatif.simulation.structure;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.aiclient.dto.AiDtos.Attribute;
import com.whatif.aiclient.dto.AiDtos.AttributeCandidates;
import com.whatif.aiclient.dto.AiDtos.StructureRequest;
import com.whatif.common.DataMode;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.error.ApiException;
import com.whatif.scenario.model.ScenarioInput;
import com.whatif.scenario.stub.BasicScenarioValidator;
import com.whatif.simulation.domain.plan.PlanState;
import com.whatif.simulation.persistence.PlanRepository;
import com.whatif.simulation.persistence.PlanRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P04 처리 규칙. 메모리 Plan 저장소 + 테스트 전용 I01 Fake. */
class StructureServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Attribute GOOD = new Attribute("ATTR_DEMO_001", "GENRE", "미디어아트", "미디어아트", "description",
            "SUGGESTED");

    private final MemoryPlans plans = new MemoryPlans();
    private final FakeAi ai = new FakeAi();
    private final StructureService service = new StructureService(ai, plans, DataMode.MOCK, Clock.systemUTC());

    private static StructureRequest request() {
        return new StructureRequest("주말 미디어아트 특별전", "EXHIBITION", "주말 오후 실내에서 진행하는 미디어아트 전시");
    }

    private static AttributeCandidates candidates(Attribute... attributes) {
        return new AttributeCandidates("mock_dictionary_1.2", List.of(attributes), DataMode.MOCK);
    }

    private static ApiErrorCode codeOf(Runnable r) {
        return assertThrows(ApiException.class, r::run).code();
    }

    @Test
    @DisplayName("정상: I01 후보를 그대로 반환·저장, DRAFT Plan(version 1, 원문·후보·사전 버전, scenario·sealed_at NULL)")
    void structuresAndStoresDraft() {
        ai.respond = r -> candidates(GOOD);
        StructureResponse r = service.structure(request(), "REQ_P04");

        assertTrue(r.planId().matches("^PLN_[0-9A-F]{32}$"));
        assertEquals(1, r.planVersion());
        assertEquals("MOCK", r.dataMode());
        assertEquals("mock_dictionary_1.2", r.dictionaryVersion());
        assertEquals(List.of(GOOD), r.attributes());
        assertEquals(List.of("REQ_P04"), ai.requestIds);

        PlanRow plan = plans.rows.get(r.planId());
        assertEquals(PlanState.DRAFT, plan.state());
        assertEquals(1, plan.version());
        assertEquals(JSON.readTree("{\"program_name\":\"주말 미디어아트 특별전\",\"event_type\":\"EXHIBITION\","
                + "\"description\":\"주말 오후 실내에서 진행하는 미디어아트 전시\"}"), JSON.readTree(plan.structureInputJson()));
        assertEquals(JSON.readTree("[{\"attr_id\":\"ATTR_DEMO_001\",\"type\":\"GENRE\",\"value\":\"미디어아트\","
                + "\"evidence_text\":\"미디어아트\",\"source_field\":\"description\",\"status\":\"SUGGESTED\"}]"),
                JSON.readTree(plan.attributesJson()));
        assertEquals("mock_dictionary_1.2", plan.dictionaryVersion());
        assertNull(plan.scenarioJson());
        assertNull(plan.sealedAt());
    }

    @Test
    @DisplayName("빈 후보 배열은 계약상 정상(minItems 없음) → 200·DRAFT 저장")
    void emptyCandidatesAllowed() {
        ai.respond = r -> candidates();
        StructureResponse r = service.structure(request(), "REQ_P04");
        assertEquals(List.of(), r.attributes());
        assertEquals("[]", plans.rows.get(r.planId()).attributesJson());
    }

    @Test
    @DisplayName("정규화: 양끝 공백·CRLF를 B1 ScenarioValidator와 똑같이 정리해 I01에 보내고 저장한다(P05·P06 원문 비교와 일치)")
    void normalizationMatchesB1() {
        ai.respond = r -> candidates();
        String rawName = "  주말 미디어아트 특별전 \t";
        String rawDesc = "\r\n 첫 줄\r\n둘째 줄  ";
        service.structure(new StructureRequest(rawName, "EXHIBITION", rawDesc), "REQ_P04");
        StructureRequest sent = ai.calls.get(0);

        ScenarioInput same = new ScenarioInput(rawName, "EXHIBITION", rawDesc, "FAC_DEMO_001", "2026-11-16", "2026-11-29",
                new ScenarioInput.Schedule(List.of("SAT", "SUN"), "14:00", "20:00", null), null, null, null, null, null, null);
        var b1 = new BasicScenarioValidator().validate(same).normalized();
        assertEquals(b1.programName(), sent.programName());
        assertEquals(b1.description(), sent.description());
        assertEquals("첫 줄\n둘째 줄", sent.description());
    }

    @Test
    @DisplayName("형식 오류 400 VALIDATION_ERROR(details.errors, field 순): 필수 누락, 공백뿐, 길이 초과, 정의 외 event_type — I01·저장 없음")
    void formatErrors() {
        assertEquals(ApiErrorCode.VALIDATION_ERROR, codeOf(() -> service.structure(
                new StructureRequest(null, "EXHIBITION", "설명"), "R")));
        assertEquals(ApiErrorCode.VALIDATION_ERROR, codeOf(() -> service.structure(
                new StructureRequest("   ", "EXHIBITION", "설명"), "R")));
        assertEquals(ApiErrorCode.VALIDATION_ERROR, codeOf(() -> service.structure(
                new StructureRequest("가".repeat(101), "EXHIBITION", "설명"), "R")));
        assertEquals(ApiErrorCode.VALIDATION_ERROR, codeOf(() -> service.structure(
                new StructureRequest("이름", "EXHIBITION", "가".repeat(5001)), "R")));
        ApiException e = assertThrows(ApiException.class, () -> service.structure(
                new StructureRequest(null, "CONCERT", null), "R"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> errors = (List<Map<String, Object>>) e.details().get("errors");
        assertEquals(List.of("description", "event_type", "program_name"), errors.stream().map(m -> m.get("field")).toList());
        assertEquals("description", e.field());
        assertEquals(0, ai.calls.size());
        assertEquals(0, plans.rows.size());
    }

    @Test
    @DisplayName("I01 오류: AI_UNAVAILABLE 502, AI_TIMEOUT 504, AI_RESPONSE_INVALID 502 — 내부 메시지 미노출, 저장 없음")
    void aiErrors() {
        ai.respond = r -> {
            throw new AiClientException(ApiErrorCode.AI_UNAVAILABLE, null, false, "connect 10.0.0.5", null);
        };
        ApiException u = assertThrows(ApiException.class, () -> service.structure(request(), "R"));
        assertEquals(502, u.code().httpStatus());
        assertEquals("AI_UNAVAILABLE", u.getMessage());
        ai.respond = r -> {
            throw new AiClientException(ApiErrorCode.AI_TIMEOUT, null, true, "read timeout", null);
        };
        assertEquals(504, codeOf(() -> service.structure(request(), "R")).httpStatus());
        assertEquals(0, plans.rows.size());
    }

    @Test
    @DisplayName("잘못된 후보는 응답 전체 거절(502 AI_RESPONSE_INVALID, 저장 없음): 상태·유형·출처·근거·중복·길이·개수·사전·data_mode")
    void invalidCandidatesRejected() {
        List<AttributeCandidates> bad = new ArrayList<>(List.of(
                candidates(new Attribute("A1", "GENRE", "v", "미디어아트", "description", "CONFIRMED")),      // 자동 확정
                candidates(new Attribute("A1", "MOOD", "v", "미디어아트", "description", "SUGGESTED")),       // 정의 외 유형
                candidates(new Attribute("A1", "GENRE", "v", "미디어아트", "title", "SUGGESTED")),           // 정의 외 출처
                candidates(new Attribute("A1", "GENRE", "v", "체험", "description", "SUGGESTED")),           // 원문에 근거 없음
                candidates(new Attribute("A1", "GENRE", "v", "오후", "program_name", "SUGGESTED")),          // 다른 필드의 근거
                candidates(new Attribute("A1", "GENRE", "v", "전시", "description", "SUGGESTED"),
                        new Attribute("A1", "FORMAT", "w", "주말", "description", "SUGGESTED")),               // ID 중복
                candidates(new Attribute("", "GENRE", "v", "전시", "description", "SUGGESTED")),             // 빈 ID
                candidates(new Attribute("A1", "GENRE", "가".repeat(501), "전시", "description", "SUGGESTED")), // 값 길이
                new AttributeCandidates("", List.of(), DataMode.MOCK),                                     // 사전 버전 없음
                new AttributeCandidates("d", List.of(), DataMode.REAL),                                    // data_mode 다름
                new AttributeCandidates("d", null, DataMode.MOCK)));                                       // 배열 없음
        List<Attribute> many = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            many.add(new Attribute("A" + i, "GENRE", "v", "전시", "description", "SUGGESTED"));
        }
        bad.add(new AttributeCandidates("d", many, DataMode.MOCK));                                        // 21개
        for (AttributeCandidates c : bad) {
            ai.respond = r -> c;
            assertEquals(ApiErrorCode.AI_RESPONSE_INVALID, codeOf(() -> service.structure(request(), "R")), c.toString());
        }
        assertEquals(0, plans.rows.size());
    }

    // ---------------- 테스트 부품 ----------------

    static final class MemoryPlans implements PlanRepository {
        final Map<String, PlanRow> rows = Collections.synchronizedMap(new HashMap<>());

        @Override
        public void insert(PlanRow row) {
            rows.put(row.planId(), row);
        }

        @Override
        public Optional<PlanRow> findById(String planId) {
            return Optional.ofNullable(rows.get(planId));
        }

        @Override
        public boolean sealIfDraft(String planId, String scenarioJson, Instant sealedAt) {
            throw new AssertionError("P04 never seals");
        }
    }

    static final class FakeAi implements InternalAiClient {
        Function<StructureRequest, AttributeCandidates> respond = r -> {
            throw new AssertionError("I01 not expected");
        };
        final List<StructureRequest> calls = new ArrayList<>();
        final List<String> requestIds = new ArrayList<>();

        @Override
        public AttributeCandidates structure(StructureRequest request, String requestId) {
            calls.add(request);
            requestIds.add(requestId);
            return respond.apply(request);
        }

        @Override public AiDtos.ValidateResponse validate(AiDtos.ValidateRequest r, String id) { throw new AssertionError("I02"); }
        @Override public AiDtos.JobAccepted createJob(AiDtos.JobRequest r, String id) { throw new AssertionError("I03"); }
        @Override public AiDtos.JobStatus getJobStatus(String j, String id) { throw new AssertionError("I04"); }
        @Override public AiDtos.JobResult getJobResult(String j, String id) { throw new AssertionError("I05"); }
        @Override public AiDtos.Health health() { throw new AssertionError("H01"); }
    }
}
