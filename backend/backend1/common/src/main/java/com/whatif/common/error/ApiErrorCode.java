package com.whatif.common.error;

/**
 * 공통 오류 코드와 HTTP 상태 (통합설계서 v1.3 부록 D, CONTRACT.md 기준).
 * 새 코드는 계약(openapi/CONTRACT)을 먼저 고친 뒤 추가한다.
 */
public enum ApiErrorCode {
    VALIDATION_ERROR(400),
    FACILITY_NOT_FOUND(404), PLAN_NOT_FOUND(404), SIMULATION_NOT_FOUND(404),
    PLAN_VERSION_CONFLICT(409), PLAN_CONTENT_CONFLICT(409), PLAN_ALREADY_USED(409),
    RESULT_NOT_READY(409), IDEMPOTENCY_CONFLICT(409),
    UNSUPPORTED_FACILITY(422), OUT_OF_SUPPORTED_RANGE(422), UNCONFIRMED_ATTRIBUTES(422),
    INVALID_SCENARIO(422), UNSUPPORTED_MOCK_SCENARIO(422),
    SIMULATION_FAILED(500), DATA_SNAPSHOT_UNAVAILABLE(500), INTERNAL_ERROR(500),
    AI_UNAVAILABLE(502), AI_RESPONSE_INVALID(502),
    AI_TIMEOUT(504);

    private final int httpStatus;
    ApiErrorCode(int httpStatus) { this.httpStatus = httpStatus; }
    public int httpStatus() { return httpStatus; }
}
