package com.whatif.aiclient.api;

import com.whatif.common.error.ApiErrorCode;

/**
 * AI 호출 실패를 계약 오류 코드로 바꾼 예외. B2는 code로 HTTP/상태를 정한다.
 * - 연결 실패·5xx → AI_UNAVAILABLE(502), 응답 스키마 불일치 → AI_RESPONSE_INVALID(502), 시간 초과 → AI_TIMEOUT(504)
 * - I03 같은 simulation_id 다른 payload → IDEMPOTENCY_CONFLICT(409)
 * - I04/I05 없는 job → AI_UNAVAILABLE, aiCode=AI_JOB_NOT_FOUND, retryable=false (B2는 FAILED 처리, 새 Job 만들지 않음)
 * - I05 결과 준비 전(409) → AI_UNAVAILABLE, aiCode=RESULT_NOT_READY, retryable=true (B2는 aiCode로 polling 분기)
 * - I05 422 → AI_RESPONSE_INVALID, aiCode=원래 코드 (UNSUPPORTED는 I04만 판정)
 * retryable은 재시도 적격성이지 실행 승인이 아니다. HTTP 클라이언트는 자동 재시도하지 않는다.
 * BAI-1.1의 I03 일시 장애는 true일 수 있으나 B2는 멱등·영속성 검증 후 i03-resend-allowed까지 true인 경우만 재전송한다.
 * 기존 클라이언트와 Worker 기본 설정은 I03 재전송을 허용하지 않는다.
 */
public class AiClientException extends RuntimeException {
    private final ApiErrorCode code;
    private final String aiCode;
    private final boolean retryable;

    public AiClientException(ApiErrorCode code, String aiCode, boolean retryable, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.aiCode = aiCode;
        this.retryable = retryable;
    }

    public ApiErrorCode code() { return code; }
    /** AI가 돌려준 원래 오류 코드(없으면 null) */
    public String aiCode() { return aiCode; }
    public boolean retryable() { return retryable; }
}
