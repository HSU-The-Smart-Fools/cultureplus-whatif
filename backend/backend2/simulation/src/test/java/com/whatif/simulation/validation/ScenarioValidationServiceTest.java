package com.whatif.simulation.validation;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.aiclient.dto.AiDtos.InputApplication;
import com.whatif.aiclient.dto.AiDtos.ValidateRequest;
import com.whatif.aiclient.dto.AiDtos.ValidateResponse;
import com.whatif.common.DataMode;
import com.whatif.common.IndoorOutdoor;
import com.whatif.common.Issue;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.error.ApiException;
import com.whatif.facility.api.FacilitySnapshot;
import com.whatif.facility.api.FacilityType;
import com.whatif.scenario.model.ScenarioInput;
import com.whatif.scenario.stub.BasicScenarioValidator;
import com.whatif.simulation.domain.plan.PlanState;
import com.whatif.simulation.persistence.PlanRepository;
import com.whatif.simulation.persistence.PlanRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P05 처리 규칙. B1 실제 ScenarioValidator(BasicScenarioValidator) + 메모리 시설·Plan + 테스트 전용 I02 Fake. */
class ScenarioValidationServiceTest {

    private static final LocalDate DEMO_ORIGIN = LocalDate.parse("2026-10-14");
    private static final FacilitySnapshot DEMO_FACILITY = new FacilitySnapshot("FAC_DEMO_001", "가상 데모 문화전시관",
            FacilityType.EXHIBITION_HALL, "DEMO", null, null, null, IndoorOutdoor.INDOOR, true);
    private static final String STRUCTURE = "{\"program_name\":\"주말 미디어아트 특별전\",\"event_type\":\"EXHIBITION\","
            + "\"description\":\"주말 오후 실내에서 진행하는 미디어아트 전시\"}";
    private static final String CANDIDATES = "[{\"attr_id\":\"ATTR_B\",\"type\":\"FORMAT\",\"value\":\"전시\","
            + "\"evidence_text\":\"전시\",\"source_field\":\"description\",\"status\":\"SUGGESTED\"},"
            + "{\"attr_id\":\"ATTR_A\",\"type\":\"GENRE\",\"value\":\"미디어아트\",\"evidence_text\":\"미디어아트\","
            + "\"source_field\":\"description\",\"status\":\"SUGGESTED\"}]";

    private final Map<String, FacilitySnapshot> facilities = new HashMap<>(Map.of("FAC_DEMO_001", DEMO_FACILITY));
    private final MemoryPlans plans = new MemoryPlans();
    private final FakeAi ai = new FakeAi();
    private final ScenarioValidationService service = new ScenarioValidationService(
            new ScenarioPreparer(new BasicScenarioValidator(), id -> Optional.ofNullable(facilities.get(id)), plans),
            new AiPrecheck(ai), new ForecastOriginPolicy(DataMode.MOCK, DEMO_ORIGIN, Clock.systemUTC()));

    /** examples/06과 같은 입력. */
    static ScenarioInput input() {
        return input("2026-11-16", "2026-11-29", List.of("SAT", "SUN"),
                new ScenarioInput.FeeInput("PAID", 5000L, null, "PER_PERSON"), List.of(), null, null);
    }

    static ScenarioInput input(String start, String end, List<String> days, ScenarioInput.FeeInput fee,
                               List<String> attributes, String planId, Integer planVersion) {
        return new ScenarioInput("주말 미디어아트 특별전", "EXHIBITION", "주말 오후 실내에서 진행하는 미디어아트 전시",
                "FAC_DEMO_001", start, end, new ScenarioInput.Schedule(days, "14:00", "20:00", null), fee, "INDOOR",
                new ScenarioInput.TargetAudienceInput(List.of("20S", "30S"), null), attributes, planId, planVersion);
    }

    /** examples/13과 같은 I02 응답. */
    static ValidateResponse example13() {
        List<InputApplication> inputs = List.of(new InputApplication("program_name", "STORED", "NOT_MODEL_VALIDATED"),
                new InputApplication("event_type", "APPLIED", "MOCK_FIXTURE_NOT_MODEL"));
        return new ValidateResponse(true, true, "mock_20261014_v1", "mock_fixture_1.3", List.of("mock_fallback_1.3"),
                inputs, List.of(Issue.of("MOCK_ONLY", "연동 시험용 가상 수치입니다.", null)), List.of(), DataMode.MOCK);
    }

    private PlanRow draft(String id, String structure, String candidates) {
        Instant t = Instant.parse("2026-10-14T03:00:00Z");
        return new PlanRow(id, 1, PlanState.DRAFT, structure, candidates, "mock_dictionary_1.2", null, t, null);
    }

    private static ApiErrorCode codeOf(Runnable r) {
        return assertThrows(ApiException.class, r::run).code();
    }

    // ---------------- 200 ----------------

    @Test
    @DisplayName("정상 입력(P04 없이 직접 입력) → I02 → 200 valid=true, AI의 snapshot·model·inputs, warnings·issues 매핑")
    void validDirectInput() {
        ai.respond = r -> example13();
        ValidationResponse r = service.validate(input(), "REQ_1");

        assertTrue(r.valid());
        assertTrue(r.facilitySupported());
        assertTrue(r.predictable());
        assertEquals(DataMode.MOCK, r.dataMode());
        assertEquals("mock_20261014_v1", r.dataSnapshotId());
        assertEquals("mock_fixture_1.3", r.modelVersion());
        assertEquals(example13().inputs(), r.inputs());
        assertEquals(example13().warnings(), r.warnings());
        assertEquals(List.of(), r.issues());
    }

    @Test
    @DisplayName("I02에 정규화 Scenario·서버가 정한 forecast_origin(MOCK 고정)·data_mode·최초 request_id를 보낸다")
    void i02RequestBuiltFromServerValues() {
        ai.respond = r -> example13();
        service.validate(input(), "REQ_TRACE");
        assertEquals(1, ai.calls.size());
        ValidateRequest sent = ai.calls.get(0);
        assertEquals(DEMO_ORIGIN, sent.forecastOrigin());
        assertEquals(DataMode.MOCK, sent.dataMode());
        assertEquals("FAC_DEMO_001", sent.simulationRequest().facilityId());
        assertEquals(List.of(), sent.simulationRequest().operatingSchedule().closedDates(), "B1 normalisation applied");
        assertEquals(List.of(), sent.confirmedAttributes());
        assertEquals(List.of("REQ_TRACE"), ai.requestIds);
    }

    @Test
    @DisplayName("업무 오류(운영일 없음) → AI 호출 없이 200 valid=false, predictable=false, snapshot·model=null, inputs=[]")
    void businessErrorSkipsAi() {
        ValidationResponse r = service.validate(input("2026-11-17", "2026-11-20", List.of("SAT", "SUN"),
                new ScenarioInput.FeeInput("PAID", 5000L, null, "PER_PERSON"), List.of(), null, null), "REQ_1");
        assertFalse(r.valid());
        assertTrue(r.facilitySupported());
        assertFalse(r.predictable());
        assertNull(r.dataSnapshotId());
        assertNull(r.modelVersion());
        assertEquals(List.of(), r.inputs());
        assertEquals(List.of("NO_OPERATING_DAY"), r.issues().stream().map(Issue::code).toList());
        assertEquals("operating_schedule.days_of_week", r.issues().get(0).field());
        assertEquals(0, ai.calls.size());
    }

    @Test
    @DisplayName("B1 미지원 시설 → AI 호출 없이 200 valid=false, facility_supported=false, issues UNSUPPORTED_FACILITY")
    void unsupportedFacility() {
        facilities.put("FAC_DEMO_001", new FacilitySnapshot("FAC_DEMO_001", "가상 데모 문화전시관",
                FacilityType.EXHIBITION_HALL, "DEMO", null, null, null, IndoorOutdoor.INDOOR, false));
        ValidationResponse r = service.validate(input(), "REQ_1");
        assertFalse(r.valid());
        assertFalse(r.facilitySupported());
        assertFalse(r.predictable());
        assertEquals(List.of(Issue.of("UNSUPPORTED_FACILITY", "UNSUPPORTED_FACILITY", "facility_id")), r.issues());
        assertEquals(0, ai.calls.size());
    }

    @Test
    @DisplayName("I02 예측 불가(UNSUPPORTED_MOCK_SCENARIO) → 200 valid=false, predictable=false, AI issues 그대로")
    void aiNotPredictable() {
        Issue mockIssue = Issue.of("UNSUPPORTED_MOCK_SCENARIO", "MOCK 고정 조건이 아닙니다.", null);
        ai.respond = r -> new ValidateResponse(true, false, null, null, List.of(), List.of(), List.of(), List.of(mockIssue),
                DataMode.MOCK);
        ValidationResponse r = service.validate(input(), "REQ_1");
        assertFalse(r.valid());
        assertTrue(r.facilitySupported());
        assertFalse(r.predictable());
        assertEquals(List.of(mockIssue), r.issues());
        assertNull(r.modelVersion());
    }

    @Test
    @DisplayName("AI가 시설 미지원이라 하면 facility_supported = B1 AND AI = false, valid=false")
    void aiSaysFacilityUnsupported() {
        ai.respond = r -> new ValidateResponse(false, false, null, null, List.of(), List.of(), List.of(),
                List.of(Issue.of("UNSUPPORTED_FACILITY", "x", "facility_id")), DataMode.MOCK);
        ValidationResponse r = service.validate(input(), "REQ_1");
        assertFalse(r.facilitySupported());
        assertFalse(r.valid());
    }

    @Test
    @DisplayName("warnings = 로컬 경고(B1, PAID 금액 없음) + AI 경고 순서")
    void localAndAiWarningsMerged() {
        ai.respond = r -> example13();
        ValidationResponse r = service.validate(input("2026-11-16", "2026-11-29", List.of("SAT", "SUN"),
                new ScenarioInput.FeeInput("PAID", null, null, null), List.of(), null, null), "REQ_1");
        assertEquals(List.of("PRICE_AMOUNT_UNKNOWN", "MOCK_ONLY"), r.warnings().stream().map(Issue::code).toList());
        assertTrue(r.valid(), "warnings do not block");
    }

    // ---------------- 400·404·409·422 ----------------

    @Test
    @DisplayName("형식 오류 → 400 VALIDATION_ERROR, details.errors=[{field, message}], field=첫 오류, AI 호출 없음")
    void formatError() {
        ApiException e = assertThrows(ApiException.class, () -> service.validate(input("2026-13-40", "2026-11-29",
                List.of("SAT"), new ScenarioInput.FeeInput("PAID", 5000L, null, "PER_PERSON"), List.of(), "PLN_1", null),
                "REQ_1"));
        assertEquals(ApiErrorCode.VALIDATION_ERROR, e.code());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> errors = (List<Map<String, Object>>) e.details().get("errors");
        assertTrue(errors.size() >= 2, "plan pair + date: " + errors);
        assertEquals(errors.get(0).get("field"), e.field());
        assertEquals(0, ai.calls.size());
    }

    @Test
    @DisplayName("없는 시설 → 404 FACILITY_NOT_FOUND, 없는 Plan → 404 PLAN_NOT_FOUND")
    void notFound() {
        facilities.clear();
        assertEquals(ApiErrorCode.FACILITY_NOT_FOUND, codeOf(() -> service.validate(input(), "REQ_1")));
        facilities.put("FAC_DEMO_001", DEMO_FACILITY);
        assertEquals(ApiErrorCode.PLAN_NOT_FOUND, codeOf(() -> service.validate(input("2026-11-16", "2026-11-29",
                List.of("SAT", "SUN"), null, List.of(), "PLN_NONE", 1), "REQ_1")));
        assertEquals(0, ai.calls.size());
    }

    @Test
    @DisplayName("Plan 버전 불일치 → 409 PLAN_VERSION_CONFLICT, DRAFT 원문 불일치 → 409 PLAN_CONTENT_CONFLICT")
    void planConflicts() {
        plans.rows.put("PLN_1", draft("PLN_1", STRUCTURE, "[]"));
        assertEquals(ApiErrorCode.PLAN_VERSION_CONFLICT, codeOf(() -> service.validate(input("2026-11-16", "2026-11-29",
                List.of("SAT", "SUN"), null, List.of(), "PLN_1", 2), "REQ_1")));

        plans.rows.put("PLN_2", draft("PLN_2", STRUCTURE.replace("미디어아트 전시\"", "미디어아트 체험\""), "[]"));
        assertEquals(ApiErrorCode.PLAN_CONTENT_CONFLICT, codeOf(() -> service.validate(input("2026-11-16", "2026-11-29",
                List.of("SAT", "SUN"), null, List.of(), "PLN_2", 1), "REQ_1")));
        assertEquals(0, ai.calls.size());
    }

    @Test
    @DisplayName("속성: Plan 없이 보냄 → 422, Plan 후보에 없는 ID → 422 UNCONFIRMED_ATTRIBUTES")
    void unconfirmedAttributes() {
        assertEquals(ApiErrorCode.UNCONFIRMED_ATTRIBUTES, codeOf(() -> service.validate(input("2026-11-16", "2026-11-29",
                List.of("SAT", "SUN"), null, List.of("ATTR_A"), null, null), "REQ_1")));
        plans.rows.put("PLN_1", draft("PLN_1", STRUCTURE, CANDIDATES));
        assertEquals(ApiErrorCode.UNCONFIRMED_ATTRIBUTES, codeOf(() -> service.validate(input("2026-11-16", "2026-11-29",
                List.of("SAT", "SUN"), null, List.of("ATTR_A", "ATTR_X"), "PLN_1", 1), "REQ_1")));
        assertEquals(0, ai.calls.size());
    }

    @Test
    @DisplayName("DRAFT Plan + 후보 속성: 원문 일치 시 ID를 후보 객체로 해소해 ID 오름차순으로 I02에 보낸다")
    void draftWithAttributesResolved() {
        plans.rows.put("PLN_1", draft("PLN_1", STRUCTURE, CANDIDATES));
        ai.respond = r -> example13();
        ValidationResponse r = service.validate(input("2026-11-16", "2026-11-29", List.of("SAT", "SUN"),
                new ScenarioInput.FeeInput("PAID", 5000L, null, "PER_PERSON"), List.of("ATTR_B", "ATTR_A"), "PLN_1", 1), "REQ_1");
        assertTrue(r.valid());
        List<AiDtos.Attribute> sent = ai.calls.get(0).confirmedAttributes();
        assertEquals(List.of("ATTR_A", "ATTR_B"), sent.stream().map(AiDtos.Attribute::attrId).toList());
        assertEquals("미디어아트", sent.get(0).evidenceText());
        assertEquals("SUGGESTED", sent.get(0).status());
        assertEquals(List.of("ATTR_A", "ATTR_B"), ai.calls.get(0).simulationRequest().confirmedAttributes());
    }

    // ---------------- I02 오류 ----------------

    @Test
    @DisplayName("I02 재시도 불가 오류 → 502 AI_UNAVAILABLE, timeout → 504 AI_TIMEOUT, 응답 스키마 불일치 → 502 AI_RESPONSE_INVALID")
    void aiErrorsMapped() {
        ai.respond = r -> {
            throw new AiClientException(ApiErrorCode.AI_UNAVAILABLE, null, false, "connection refused: secret-host", null);
        };
        ApiException unavailable = assertThrows(ApiException.class, () -> service.validate(input(), "REQ_1"));
        assertEquals(ApiErrorCode.AI_UNAVAILABLE, unavailable.code());
        assertEquals(502, unavailable.code().httpStatus());
        assertEquals("AI_UNAVAILABLE", unavailable.getMessage(), "internal message must not leak");

        ai.respond = r -> {
            throw new AiClientException(ApiErrorCode.AI_TIMEOUT, null, true, "read timed out", null);
        };
        assertEquals(504, codeOf(() -> service.validate(input(), "REQ_1")).httpStatus());

        ai.respond = r -> {
            throw new AiClientException(ApiErrorCode.AI_RESPONSE_INVALID, null, false, "bad json", null);
        };
        assertEquals(ApiErrorCode.AI_RESPONSE_INVALID, codeOf(() -> service.validate(input(), "REQ_1")));
    }

    @Test
    @DisplayName("I02 응답이 요청과 맞지 않으면 502 AI_RESPONSE_INVALID: data_mode 다름, predictable인데 model 없음, 배열 null")
    void malformedAiResponse() {
        ai.respond = r -> new ValidateResponse(true, true, "s", "m", List.of(), List.of(), List.of(), List.of(), DataMode.REAL);
        assertEquals(ApiErrorCode.AI_RESPONSE_INVALID, codeOf(() -> service.validate(input(), "REQ_1")));
        ai.respond = r -> new ValidateResponse(true, true, "s", null, List.of(), List.of(), List.of(), List.of(), DataMode.MOCK);
        assertEquals(ApiErrorCode.AI_RESPONSE_INVALID, codeOf(() -> service.validate(input(), "REQ_1")));
        ai.respond = r -> new ValidateResponse(true, true, "s", "m", List.of(), null, List.of(), List.of(), DataMode.MOCK);
        assertEquals(ApiErrorCode.AI_RESPONSE_INVALID, codeOf(() -> service.validate(input(), "REQ_1")));
    }

    @Test
    @DisplayName("P05는 Plan을 바꾸지 않는다(SEALED·DRAFT 모두 조회만)")
    void planNeverModified() {
        plans.rows.put("PLN_1", draft("PLN_1", STRUCTURE, CANDIDATES));
        ai.respond = r -> example13();
        service.validate(input("2026-11-16", "2026-11-29", List.of("SAT", "SUN"), null, List.of("ATTR_A"), "PLN_1", 1), "REQ_1");
        assertEquals(0, plans.writes);
    }

    // ---------------- 테스트 부품 ----------------

    static final class MemoryPlans implements PlanRepository {
        final Map<String, PlanRow> rows = new HashMap<>();
        int writes;

        @Override
        public void insert(PlanRow row) {
            writes++;
            rows.put(row.planId(), row);
        }

        @Override
        public Optional<PlanRow> findById(String planId) {
            return Optional.ofNullable(rows.get(planId));
        }

        @Override
        public boolean sealIfDraft(String planId, String scenarioJson, Instant sealedAt) {
            writes++;
            return false;
        }
    }

    static final class FakeAi implements InternalAiClient {
        Function<ValidateRequest, ValidateResponse> respond = r -> {
            throw new AssertionError("I02 must not be called");
        };
        final List<ValidateRequest> calls = new ArrayList<>();
        final List<String> requestIds = new ArrayList<>();

        @Override
        public ValidateResponse validate(ValidateRequest request, String requestId) {
            calls.add(request);
            requestIds.add(requestId);
            return respond.apply(request);
        }

        @Override public AiDtos.AttributeCandidates structure(AiDtos.StructureRequest r, String id) { throw new AssertionError("I01"); }
        @Override public AiDtos.JobAccepted createJob(AiDtos.JobRequest r, String id) { throw new AssertionError("I03"); }
        @Override public AiDtos.JobStatus getJobStatus(String j, String id) { throw new AssertionError("I04"); }
        @Override public AiDtos.JobResult getJobResult(String j, String id) { throw new AssertionError("I05"); }
        @Override public AiDtos.Health health() { throw new AssertionError("H01"); }
    }

    // ForecastOriginPolicy

    @Test
    @DisplayName("forecast_origin: 서울 날짜(UTC 15:30 → 다음날), MOCK 고정값, REAL에 고정값 설정 거절")
    void forecastOriginPolicy() {
        Clock utcLate = Clock.fixed(Instant.parse("2026-10-13T15:30:00Z"), ZoneOffset.UTC);
        assertEquals(LocalDate.parse("2026-10-14"), new ForecastOriginPolicy(DataMode.REAL, null, utcLate).forecastOrigin());
        assertEquals(DEMO_ORIGIN, new ForecastOriginPolicy(DataMode.MOCK, DEMO_ORIGIN, utcLate).forecastOrigin());
        assertThrows(IllegalArgumentException.class, () -> new ForecastOriginPolicy(DataMode.REAL, DEMO_ORIGIN, utcLate));
    }
}
