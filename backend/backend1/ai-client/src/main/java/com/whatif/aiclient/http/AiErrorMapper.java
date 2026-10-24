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
 * 4xx는 아래 가정(1.3.1 O-09~O-11 결정 대기). 모두 retryable=false.
 */
final class AiErrorMapper {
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
        // 1.3.1 O-09~O-11 결정 대기: 아래 4xx 매핑은 가정이다.
        ApiErrorCode code;
        if (op == AiOperation.I03 && status == 409) {
            code = ApiErrorCode.IDEMPOTENCY_CONFLICT;
        } else if ((op == AiOperation.I04 || op == AiOperation.I05) && status == 404) {
            code = ApiErrorCode.AI_UNAVAILABLE;   // aiCode=AI_JOB_NOT_FOUND. code 값은 B2 확인 대기
        } else if (op == AiOperation.I05 && status == 409) {
            code = ApiErrorCode.RESULT_NOT_READY;
        } else if ((op == AiOperation.I03 || op == AiOperation.I05) && status == 422) {
            code = as422(aiCode);
        } else {
            code = ApiErrorCode.AI_UNAVAILABLE;   // 400·401·403 등: 설정·요청 문제로 보고 재시도하지 않는다
        }
        return new AiClientException(code, aiCode, false, msg, null);
    }

    private static ApiErrorCode as422(String aiCode) {
        for (ApiErrorCode c : ApiErrorCode.values()) {
            if (c.name().equals(aiCode) && c.httpStatus() == 422) return c;
        }
        return ApiErrorCode.AI_RESPONSE_INVALID;
    }
}
