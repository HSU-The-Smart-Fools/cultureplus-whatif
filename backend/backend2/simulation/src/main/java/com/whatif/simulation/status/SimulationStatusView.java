package com.whatif.simulation.status;

import tools.jackson.databind.JsonNode;

import java.util.List;

/**
 * P07 응답 (openapi SimulationStatus, examples/09·10·23). 필드 9개뿐이다(additionalProperties:false):
 * plan_id·created_at은 스키마에 없어 넣지 않는다. JSON 키는 앱 전역 SNAKE_CASE로 snake_case가 된다.
 *
 * @param currentStep DISPATCH|PREDICT|SAVE_RESULT 또는 null
 * @param error       저장된 error_jsonb(ApiError.error 형식) 또는 null
 * @param updatedAt   +09:00 오프셋 ISO-8601 (openapi pattern)
 */
public record SimulationStatusView(
        String simulationId,
        String status,
        int progress,
        int pollAfterMs,
        String currentStep,
        List<StepView> steps,
        JsonNode error,
        String dataMode,
        String updatedAt) {

    public record StepView(String code, String status) {
    }
}
