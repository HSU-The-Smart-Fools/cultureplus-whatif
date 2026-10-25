package com.whatif.aiclient.stub;

import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.common.DataMode;
import com.whatif.common.Issue;
import com.whatif.scenario.model.NormalizedScenario;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * STUB: MOCK 고정 응답 (examples/13·15·16·17·18 값). whatif.ai.client=fixture(기본)일 때 B1Beans가 쓴다. http는 HttpInternalAiClient.
 * B2 테스트 대역으로도 남긴다(삭제하지 않음).
 * prediction은 wiring(B1Beans)이 examples/17의 prediction을 JSON 파싱해 Supplier로 넘긴다.
 * simulation_id → 같은 job id를 돌려줘 I03 멱등을 흉내 낸다.
 * I02: CONTRACT 1장 MOCK 고정 조건 항목(FAC_DEMO_001 / EXHIBITION / 2026-11-16~29 / SAT,SUN / 14:00~20:00)과 1장 closed_dates 항목(closed_dates 비어 있음)의
 * 고정 조건이면 examples/13, 아니면 predictable=false + UNSUPPORTED_MOCK_SCENARIO. STORED 필드는 판정에 쓰지 않는다.
 */
public final class FixtureInternalAiClient implements InternalAiClient {
    public static final String SNAPSHOT = "mock_20261014_v1";
    public static final String MODEL = "mock_fixture_1.3";
    /** MOCK 고정 응답 선택에 쓰는 입력(examples/13 APPLIED). 나머지는 STORED. */
    private static final List<String> MOCK_APPLIED = List.of("event_type", "facility_id", "start_date", "end_date", "operating_schedule");
    private final Supplier<Map<String, Object>> prediction;
    private final Map<String, String> jobs = new ConcurrentHashMap<>();

    public FixtureInternalAiClient(Supplier<Map<String, Object>> prediction) { this.prediction = prediction; }

    @Override public AiDtos.AttributeCandidates structure(AiDtos.StructureRequest r, String requestId) {
        return new AiDtos.AttributeCandidates("mock_dictionary_1.2", List.of(), DataMode.MOCK);
    }

    @Override public AiDtos.ValidateResponse validate(AiDtos.ValidateRequest r, String requestId) {
        String outside = firstOutsideMockScope(r.simulationRequest());
        if (outside != null) {
            return new AiDtos.ValidateResponse(true, false, null, null, List.of(), List.of(), List.of(),
                    List.of(Issue.of("UNSUPPORTED_MOCK_SCENARIO", "MOCK 고정 조건이 아닙니다.", outside)), DataMode.MOCK);
        }
        return new AiDtos.ValidateResponse(true, true, SNAPSHOT, MODEL, List.of("mock_fallback_1.3"),
                inputs(r.simulationRequest()), List.of(Issue.of("MOCK_ONLY", "연동 시험용 가상 수치입니다.", null)),
                List.of(), DataMode.MOCK);
    }

    /** MOCK 고정 조건에서 처음 어긋난 필드 경로. 모두 맞으면 null. */
    static String firstOutsideMockScope(NormalizedScenario s) {
        NormalizedScenario.Schedule o = s.operatingSchedule();
        if (!"FAC_DEMO_001".equals(s.facilityId())) return "facility_id";
        if (s.eventType() != NormalizedScenario.EventType.EXHIBITION) return "event_type";
        if (!LocalDate.of(2026, 11, 16).equals(s.startDate())) return "start_date";
        if (!LocalDate.of(2026, 11, 29).equals(s.endDate())) return "end_date";
        if (!List.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY).equals(o.daysOfWeek())) return "operating_schedule.days_of_week";
        if (!LocalTime.of(14, 0).equals(o.startTime())) return "operating_schedule.start_time";
        if (!LocalTime.of(20, 0).equals(o.endTime())) return "operating_schedule.end_time";
        if (!o.closedDates().isEmpty()) return "operating_schedule.closed_dates";
        return null;
    }

    /** examples/13 inputs. confirmed_attributes가 있으면 STORED/NOT_MODEL_VALIDATED(계약에 명시 없음, CONTRACT 2장 Plan과 설명 속성: 특징에 자동 투입 안 함). */
    private static List<AiDtos.InputApplication> inputs(NormalizedScenario s) {
        List<AiDtos.InputApplication> in = new ArrayList<>();
        for (String f : List.of("program_name", "event_type", "description", "facility_id", "start_date", "end_date",
                "operating_schedule", "fee", "indoor_outdoor", "target_audience")) {
            in.add(MOCK_APPLIED.contains(f) ? new AiDtos.InputApplication(f, "APPLIED", "MOCK_FIXTURE_NOT_MODEL")
                    : new AiDtos.InputApplication(f, "STORED", "NOT_MODEL_VALIDATED"));
        }
        in.add(s.confirmedAttributes().isEmpty()
                ? new AiDtos.InputApplication("confirmed_attributes", "NOT_APPLICABLE", "NO_ATTRIBUTES_SELECTED")
                : new AiDtos.InputApplication("confirmed_attributes", "STORED", "NOT_MODEL_VALIDATED"));
        return in;
    }

    @Override public AiDtos.JobAccepted createJob(AiDtos.JobRequest r, String requestId) {
        String id = jobs.computeIfAbsent(r.simulationId(), s -> "JOB_" + s);
        return new AiDtos.JobAccepted(id, r.simulationId(), "ACCEPTED", r.dataSnapshotId(), r.modelVersion(), DataMode.MOCK);
    }

    @Override public AiDtos.JobStatus getJobStatus(String aiJobId, String requestId) {
        return new AiDtos.JobStatus(aiJobId, simulationOf(aiJobId), "COMPLETED", 100,
                List.of(new AiDtos.Step("DISPATCH", "COMPLETED"), new AiDtos.Step("PREDICT", "COMPLETED"),
                        new AiDtos.Step("SAVE_RESULT", "COMPLETED")), null);
    }

    @Override public AiDtos.JobResult getJobResult(String aiJobId, String requestId) {
        return new AiDtos.JobResult(aiJobId, simulationOf(aiJobId), "COMPLETED", DataMode.MOCK,
                java.time.LocalDate.parse("2026-10-14"), prediction.get());
    }

    @Override public AiDtos.Health health() { return new AiDtos.Health("READY", "cultureplus-ai", DataMode.MOCK, MODEL); }

    private String simulationOf(String aiJobId) {
        return jobs.entrySet().stream().filter(e -> e.getValue().equals(aiJobId)).map(Map.Entry::getKey).findFirst()
                .orElse(aiJobId.startsWith("JOB_") ? aiJobId.substring(4) : aiJobId);
    }
}
