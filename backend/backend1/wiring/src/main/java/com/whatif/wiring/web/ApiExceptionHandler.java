package com.whatif.wiring.web;

import com.whatif.common.error.ApiError;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

import java.util.List;
import java.util.Map;

/**
 * 모든 오류 응답을 openapi ApiError {"error": {...}}로 만든다. B1·B2 공통.
 * - ApiException → code.httpStatus()
 * - 본문 파싱 실패(모르는 키, 명시적 null, 타입 오류), 쿼리 파라미터 타입·누락·제약 위반 → 400 VALIDATION_ERROR
 * - 그 밖의 예외 → 500 INTERNAL_ERROR. 예외 메시지·원문은 응답에 넣지 않고 로그에만 남긴다(CONTRACT 131행).
 * - 계약에 코드가 없는 Spring 표준 오류(없는 경로 404, 메서드 405, 미디어 타입 415 등)는 Spring 기본 응답을 그대로 둔다.
 */
@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ApiError> api(ApiException e, HttpServletRequest req) {
        return body(e.code(), e.getMessage(), e.field(), e.details(), req);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> unreadable(HttpMessageNotReadableException e, HttpServletRequest req) {
        return validation(fieldOf(e), req);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiError> typeMismatch(MethodArgumentTypeMismatchException e, HttpServletRequest req) {
        return validation(e.getName(), req);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    ResponseEntity<ApiError> missingParam(MissingServletRequestParameterException e, HttpServletRequest req) {
        return validation(e.getParameterName(), req);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ApiError> methodValidation(HandlerMethodValidationException e, HttpServletRequest req) {
        String field = e.getParameterValidationResults().stream()
                .map(r -> r.getMethodParameter().getParameterName()).findFirst().orElse(null);
        return validation(field, req);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<?> other(Exception e, HttpServletRequest req) {
        if (e instanceof ErrorResponse er && er.getStatusCode().is4xxClientError()) {
            return ResponseEntity.status(er.getStatusCode()).body(er.getBody());
        }
        log.error("Unhandled exception request_id={}", RequestIdFilter.current(req), e);
        return body(ApiErrorCode.INTERNAL_ERROR, ApiErrorCode.INTERNAL_ERROR.name(), null, Map.of(), req);
    }

    private static ResponseEntity<ApiError> validation(String field, HttpServletRequest req) {
        return body(ApiErrorCode.VALIDATION_ERROR, ApiErrorCode.VALIDATION_ERROR.name(), field, Map.of(), req);
    }

    private static ResponseEntity<ApiError> body(ApiErrorCode code, String message, String field,
                                                 Map<String, Object> details, HttpServletRequest req) {
        return ResponseEntity.status(HttpStatus.valueOf(code.httpStatus()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiError.of(code, message, field, details, RequestIdFilter.current(req)));
    }

    /** Jackson 경로를 "operating_schedule.closed_dates[0]" 형태로. 알 수 없으면 null. */
    static String fieldOf(HttpMessageNotReadableException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof JacksonException je) {
                StringBuilder sb = new StringBuilder();
                List<JacksonException.Reference> path = je.getPath();
                for (JacksonException.Reference r : path) {
                    if (r.getPropertyName() != null) {
                        if (!sb.isEmpty()) sb.append('.');
                        sb.append(r.getPropertyName());
                    } else if (r.getIndex() >= 0) {
                        sb.append('[').append(r.getIndex()).append(']');
                    }
                }
                if (je instanceof UnrecognizedPropertyException u && !sb.toString().endsWith(u.getPropertyName())) {
                    if (!sb.isEmpty()) sb.append('.');
                    sb.append(u.getPropertyName());
                }
                return sb.isEmpty() ? null : sb.toString();
            }
        }
        return null;
    }
}
