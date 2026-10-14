package com.whatif.aiclient.stub;

import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.common.DataMode;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * STUB: MOCK 고정 응답 (examples/13·15·16·17·18 값). 10/14 오전 HttpInternalAiClient로 교체.
 * prediction은 wiring(B1Beans)이 examples/17의 prediction을 JSON 파싱해 Supplier로 넘긴다.
 * simulation_id → 같은 job id를 돌려줘 I03 멱등을 흉내 낸다.
 */
public final class FixtureInternalAiClient implements InternalAiClient {
    public static final String SNAPSHOT = "mock_20261014_v1";
    public static final String MODEL = "mock_fixture_1.3";
    private final Supplier<Map<String, Object>> prediction;
    private final Map<String, String> jobs = new ConcurrentHashMap<>();

    public FixtureInternalAiClient(Supplier<Map<String, Object>> prediction) { this.prediction = prediction; }

    @Override public AiDtos.AttributeCandidates structure(AiDtos.StructureRequest r, String requestId) {
        return new AiDtos.AttributeCandidates("mock_dictionary_1.2", List.of(), DataMode.MOCK);
    }

    @Override public AiDtos.ValidateResponse validate(AiDtos.ValidateRequest r, String requestId) {
        return new AiDtos.ValidateResponse(true, true, SNAPSHOT, MODEL, List.of("mock_fallback_1.3"),
                List.of(), List.of(), List.of(), DataMode.MOCK);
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
