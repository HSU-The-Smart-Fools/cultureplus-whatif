package com.whatif.common.error;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;

/** openapi ApiError. 모든 오류 응답 본문은 {"error": ErrorDetail} 하나다. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ApiError(@JsonProperty("error") ErrorDetail error) {

    public static ApiError of(ApiErrorCode code, String message, String field, Map<String, Object> details, String requestId) {
        return new ApiError(new ErrorDetail(code.name(), message, field, details, requestId));
    }
}
