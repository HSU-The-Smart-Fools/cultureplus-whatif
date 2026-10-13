package com.whatif.aiclient.dto;

import com.whatif.common.DataMode;
import com.whatif.common.Issue;
import com.whatif.scenario.model.NormalizedScenario;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 내부 AI 계약 DTO (openapi_v1.3 AI* 스키마). JSON은 전역 SNAKE_CASE.
 * AI 결과의 prediction은 B2가 JSONB로 그대로 저장하므로 Map 트리로 둔다(AiResultValidator가 검사).
 */
public final class AiDtos {
    private AiDtos() { }

    public record Attribute(String attrId, String type, String value, String evidenceText, String sourceField, String status) { }

    /** I01 */
    public record StructureRequest(String programName, String eventType, String description) { }
    public record AttributeCandidates(String dictionaryVersion, List<Attribute> attributes, DataMode dataMode) { }

    /** I02 */
    public record ValidateRequest(NormalizedScenario simulationRequest, List<Attribute> confirmedAttributes,
                                  LocalDate forecastOrigin, DataMode dataMode) { }
    public record InputApplication(String field, String status, String reasonCode) { }
    public record ValidateResponse(boolean facilitySupported, boolean predictable, String dataSnapshotId, String modelVersion,
                                   List<String> fallbackModelVersions, List<InputApplication> inputs,
                                   List<Issue> warnings, List<Issue> issues, DataMode dataMode) { }

    /** I03 */
    public record JobRequest(String simulationId, LocalDate forecastOrigin, String dataSnapshotId, String modelVersion,
                             DataMode dataMode, NormalizedScenario simulationRequest, List<Attribute> confirmedAttributes) { }
    public record JobAccepted(String aiJobId, String simulationId, String status, String dataSnapshotId,
                              String modelVersion, DataMode dataMode) { }

    /** I04. status: ACCEPTED/QUEUED/RUNNING/COMPLETED/FALLBACK/UNSUPPORTED/FAILED */
    public record Step(String code, String status) { }
    public record JobStatus(String aiJobId, String simulationId, String status, int progress, List<Step> steps,
                            Map<String, Object> error) { }

    /** I05. status: COMPLETED/FALLBACK. prediction = PredictionPayload JSON 트리 */
    public record JobResult(String aiJobId, String simulationId, String status, DataMode dataMode,
                            LocalDate forecastOrigin, Map<String, Object> prediction) { }

    /** H01 */
    public record Health(String status, String service, DataMode dataMode, String modelVersion) { }
}
