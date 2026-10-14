package com.whatif.common.error;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * B1·B2 공통. 이 예외를 던지면 wiring의 ApiExceptionHandler가 code.httpStatus()와 ApiError 본문으로 바꾼다.
 * message 기본값은 코드 이름(examples 19·20·22). 내부 예외 메시지·원문·secret을 message/details에 넣지 않는다.
 */
public class ApiException extends RuntimeException {
    private final ApiErrorCode code;
    private final String field;
    private final Map<String, Object> details;

    public ApiException(ApiErrorCode code) { this(code, code.name(), null, Map.of()); }

    public ApiException(ApiErrorCode code, String message, String field, Map<String, Object> details) {
        super(message);
        this.code = code;
        this.field = field;
        this.details = details == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(details));
    }

    public ApiErrorCode code() { return code; }
    public String field() { return field; }
    public Map<String, Object> details() { return details; }
}
