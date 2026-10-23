package com.whatif.simulation.admission;

/**
 * P06 202 응답 (openapi SimulationAccepted, examples/08). 최초 접수 때 만든 값을 accepted_response_jsonb에 저장하고,
 * 같은 Idempotency-Key·같은 해시의 재전송에는 저장된 값을 그대로 돌려준다.
 * JSON 키는 앱 전역 SNAKE_CASE로 snake_case가 된다. 날짜·시각은 계약 문자열 그대로 보관한다.
 *
 * @param forecastOrigin yyyy-MM-dd (서울 날짜)
 * @param createdAt      +09:00 오프셋 ISO-8601 (openapi pattern)
 */
public record SimulationAccepted(
        String simulationId,
        String planId,
        String status,
        String dataMode,
        String forecastOrigin,
        int pollAfterMs,
        String statusUrl,
        String resultUrl,
        String createdAt) {
}
