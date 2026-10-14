package com.whatif.common.error;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * openapi ErrorDetail {code, message, field, details, request_id}. field만 null 가능.
 * B2 전역 Jackson 설정(naming·inclusion)과 상관없이 같은 키가 나오도록 키 이름과 ALWAYS를 고정한다.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ErrorDetail(
        @JsonProperty("code") String code,
        @JsonProperty("message") String message,
        @JsonProperty("field") String field,
        @JsonProperty("details") Map<String, Object> details,
        @JsonProperty("request_id") String requestId) {

    public ErrorDetail {
        details = details == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(details));
    }
}
