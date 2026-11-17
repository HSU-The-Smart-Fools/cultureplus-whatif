package com.whatif.aiclient.http;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.common.error.ApiErrorCode;

/**
 * AI 호출 실패 → AiClientException(code, aiCode, retryable). aiCode에는 AI가 준 원래 error.code를 담는다(없으면 null).
 * 메시지에는 작업 이름·상태 코드·원인 종류만 넣는다(키·헤더·본문 값은 넣지 않는다).
 *
 * | 상황                                   | code                | retryable   |
 * | read timeout                           | AI_TIMEOUT          | I04·I05만 true |
 * | 연결 실패, connect timeout, 5xx        | AI_UNAVAILABLE      | I04·I05만 true |
 * | 스키마 위반, JSON 오류, 빈 본문, 4xx인데 본문이 ApiError가 아님, 성공 코드가 계약과 다름 | AI_RESPONSE_INVALID | false |
 * 4xx는 CONTRACT 8장 "내부 API 4xx 처리" 잠정 규칙(O-09~O-11, AI 확인 대기). I05 409만 retryable=true, 나머지는 false.
 * | I03 409                     | IDEMPOTENCY_CONFLICT                         | false |
 * | I04·I05 404 AI_JOB_NOT_FOUND | AI_UNAVAILABLE (aiCode=AI_JOB_NOT_FOUND)     | false |
 * | I05 409 RESULT_NOT_READY     | AI_UNAVAILABLE (aiCode=RESULT_NOT_READY)     | true  | B2는 aiCode로 polling 분기
 * | I05 409 그 밖의 코드          | AI_RESPONSE_INVALID (aiCode=원래 코드)        | false | O-10은 RESULT_NOT_READY만 정한다
 * | I03 422                     | 공개 422 코드면 그 코드, 아니면 AI_RESPONSE_INVALID | false |
 * | I05 422                     | AI_RESPONSE_INVALID (aiCode=원래 코드). UNSUPPORTED는 I04만 판정 | false |
 * | 그 밖의 4xx(400·401·403 등)   | AI_UNAVAILABLE                               | false |
 */
final class AiErrorMapper {
    private static final String RESULT_NOT_READY = "RESULT_NOT_READY";

    private AiErrorMapper() { }

    static AiClientException timeout(AiOperation op, Throwable cause) {
        return new AiClientException(ApiErrorCode.AI_TIMEOUT, null, op.transientRetryable(), op + " read timeout", cause);
    }

    static AiClientException unavailable(AiOperation op, String why, Throwable cause) {
        return new AiClientException(ApiErrorCode.AI_UNAVAILABLE, null, op.transientRetryable(), op + " " + why, cause);
    }

    static AiClientException invalid(AiOperation op, String why, Throwable cause) {
        return new AiClientException(ApiErrorCode.AI_RESPONSE_INVALID, null, false, op + " response invalid: " + why, cause);
    }

    /**
     * 성공 코드가 아닌 HTTP 응답.
     * @param aiCode 본문이 ApiError 스키마를 통과했을 때의 error.code, 아니면 null
     * @param apiErrorBody 본문이 ApiError 스키마를 통과했는지
     */
    static AiClientException status(AiOperation op, int status, String aiCode, boolean apiErrorBody) {
        String msg = op + " HTTP " + status + (aiCode == null ? "" : " " + aiCode);
        if (status >= 500) {
            // 5xx는 본문과 관계없이 AI 장애(프록시의 HTML 502/503 포함)
            return new AiClientException(ApiErrorCode.AI_UNAVAILABLE, aiCode, op.transientRetryable(), msg, null);
        }
        if (status >= 200 && status < 300) {
            return new AiClientException(ApiErrorCode.AI_RESPONSE_INVALID, null, false,
                    msg + " (contract " + op.successStatus + ")", null);
        }
        if (!apiErrorBody) {
            return new AiClientException(ApiErrorCode.AI_RESPONSE_INVALID, null, false, msg + " body is not ApiError", null);
        }
        // CONTRACT 8장 내부 API 4xx 잠정 규칙(O-09~O-11). AI 확인 뒤 바뀔 수 있다.
        ApiErrorCode code;
        if (op == AiOperation.I03 && status == 409) {
            code = ApiErrorCode.IDEMPOTENCY_CONFLICT;
        } else if ((op == AiOperation.I04 || op == AiOperation.I05) && status == 404) {
            code = ApiErrorCode.AI_UNAVAILABLE;   // aiCode=AI_JOB_NOT_FOUND → B2가 새 Job 없이 FAILED
        } else if (op == AiOperation.I05 && status == 409) {
            if (!RESULT_NOT_READY.equals(aiCode)) {
                // O-10은 RESULT_NOT_READY만 정한다. 미등록 코드는 계약과 다른 응답으로 본다.
                return new AiClientException(ApiErrorCode.AI_RESPONSE_INVALID, aiCode, false, msg, null);
            }
            // 결과 준비 전. Public RESULT_NOT_READY(P08)와 별개라 code로 내보내지 않고 aiCode로만 전달한다.
            return new AiClientException(ApiErrorCode.AI_UNAVAILABLE, aiCode, true, msg, null);
        } else if (op == AiOperation.I03 && status == 422) {
            code = as422(aiCode);
        } else if (op == AiOperation.I05 && status == 422) {
            code = ApiErrorCode.AI_RESPONSE_INVALID;   // 422 공개 코드라도 FAILED의 원인으로 새지 않게 한다
        } else {
            code = ApiErrorCode.AI_UNAVAILABLE;   // 400·401·403 등: 설정·요청 문제로 보고 재시도하지 않는다
        }
        return new AiClientException(code, aiCode, false, msg, null);
    }

    static AiClientException timeout(AiOperation op, Throwable cause, boolean bai11) {
        if (bai11 && op == AiOperation.I03)
            return new AiClientException(ApiErrorCode.AI_TIMEOUT, null, true, op + " read timeout", cause);
        return timeout(op, cause);
    }

    static AiClientException unavailable(AiOperation op, String why, Throwable cause, boolean bai11) {
        if (bai11 && op == AiOperation.I03)
            return new AiClientException(ApiErrorCode.AI_UNAVAILABLE, null, true, op + " " + why, cause);
        return unavailable(op, why, cause);
    }

    /** Retry eligibility is not authorization: the Worker must also have i03-resend-allowed=true. */
    static AiClientException status(AiOperation op, int status, String aiCode, boolean body, boolean bai11) {
        // BAI-1.1 calculation failures are permanent for polling/result retrieval too.
        // Preserve the legacy 1.3 policy; gateway failures still use the existing transient path.
        if (bai11 && status == 500)
            return new AiClientException(ApiErrorCode.AI_UNAVAILABLE, aiCode, false, op + " HTTP " + status, null);
        if (bai11 && status == 429 && body && "AI_BUSY".equals(aiCode))
            return new AiClientException(ApiErrorCode.AI_UNAVAILABLE, aiCode, true, op + " HTTP " + status, null);
        if (bai11 && op == AiOperation.I03) {
            if (status == 502 || status == 503 || status == 504 || (status == 429 && body && "AI_BUSY".equals(aiCode)))
                return new AiClientException(ApiErrorCode.AI_UNAVAILABLE, aiCode, true, op + " HTTP " + status, null);
            if (status >= 500)
                return new AiClientException(ApiErrorCode.AI_UNAVAILABLE, aiCode, false, op + " HTTP " + status, null);
        }
        return status(op, status, aiCode, body);
    }

    private static ApiErrorCode as422(String aiCode) {
        for (ApiErrorCode c : ApiErrorCode.values()) {
            if (c.name().equals(aiCode) && c.httpStatus() == 422) return c;
        }
        return ApiErrorCode.AI_RESPONSE_INVALID;
    }
}
