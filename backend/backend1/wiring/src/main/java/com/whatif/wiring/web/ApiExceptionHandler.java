package com.whatif.wiring.web;

import com.whatif.common.error.ApiError;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.exc.UnrecognizedPropertyException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 모든 오류 응답을 openapi ApiError {"error": {...}}로 만든다. B1·B2 공통.
 * - ApiException → code.httpStatus()
 * - 본문 파싱 실패(모르는 키, 명시적 null, 타입 오류), 헤더·쿼리 파라미터 누락·타입·제약 위반, @Valid 본문 오류,
 *   그 밖의 상태 400 Spring 오류 → 400 VALIDATION_ERROR (problem+json으로 내보내지 않는다)
 * - 제약 위반은 details.errors = [{field, message}] 전체(field 경로순), 최상위 field = 첫 오류.
 *   field는 JSON 경로(snake_case) 또는 헤더·파라미터 이름. message는 제약 메시지만(입력값은 넣지 않는다).
 * - 프레임워크 오류(CONTRACT 8장 "프레임워크 기본 오류도 공통 ApiError로"): 없는 경로 404 ROUTE_NOT_FOUND,
 *   405 METHOD_NOT_ALLOWED(Allow 헤더 유지), 406 NOT_ACCEPTABLE, 415 UNSUPPORTED_MEDIA_TYPE.
 *   message는 코드 이름이고 경로·메서드·헤더 원문은 넣지 않는다. Spring 예외의 헤더(Allow 등)는 유지한다.
 * - 그 밖의 예외 → 500 INTERNAL_ERROR. 예외 메시지·원문은 응답에 넣지 않고 로그에만 남긴다
 *   (CONTRACT 8장 저장 경계와 배포: 예외 메시지·원문·secret 비공개).
 * - 계약에 코드가 없는 그 밖의 Spring 4xx는 Spring 기본 응답(헤더 포함)을 그대로 둔다.
 */
@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);
    /** 406 직접 쓰기용. ApiError·ErrorDetail은 키 이름·inclusion을 어노테이션으로 고정해 전역 설정과 무관하다. */
    private static final JsonMapper JSON = JsonMapper.builder().build();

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

    @ExceptionHandler(MissingRequestHeaderException.class)
    ResponseEntity<ApiError> missingHeader(MissingRequestHeaderException e, HttpServletRequest req) {
        return validation(e.getHeaderName(), req);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiError> bodyNotValid(MethodArgumentNotValidException e, HttpServletRequest req) {
        List<FieldMessage> errors = new ArrayList<>();
        for (ObjectError oe : e.getBindingResult().getAllErrors()) errors.add(fromObjectError(oe, ""));
        return violations(errors, req);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ApiError> methodValidation(HandlerMethodValidationException e, HttpServletRequest req) {
        List<FieldMessage> errors = new ArrayList<>();
        for (ParameterValidationResult r : e.getParameterValidationResults()) {
            if (r instanceof ParameterErrors pe) {
                String base = isBody(r.getMethodParameter()) ? "" : paramName(r.getMethodParameter());
                for (ObjectError oe : pe.getAllErrors()) errors.add(fromObjectError(oe, base));
            } else {
                String field = join(paramName(r.getMethodParameter()), container(r.getContainerIndex(), r.getContainerKey()));
                for (MessageSourceResolvable m : r.getResolvableErrors()) errors.add(new FieldMessage(field, m.getDefaultMessage()));
            }
        }
        return violations(errors, req);
    }

    /** 클래스에 @Validated가 붙은 컨트롤러는 Spring MVC 대신 AOP 메서드 검증이 돌아 이 예외가 난다. */
    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<ApiError> constraintViolation(ConstraintViolationException e, HttpServletRequest req) {
        List<FieldMessage> errors = new ArrayList<>();
        for (ConstraintViolation<?> v : e.getConstraintViolations()) errors.add(new FieldMessage(pathOf(v), v.getMessage()));
        return violations(errors, req);
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    ResponseEntity<ApiError> routeNotFound(Exception e, HttpServletRequest req) {
        return framework(ApiErrorCode.ROUTE_NOT_FOUND, e, req);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiError> methodNotAllowed(HttpRequestMethodNotSupportedException e, HttpServletRequest req) {
        return framework(ApiErrorCode.METHOD_NOT_ALLOWED, e, req);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ApiError> unsupportedMediaType(HttpMediaTypeNotSupportedException e, HttpServletRequest req) {
        return framework(ApiErrorCode.UNSUPPORTED_MEDIA_TYPE, e, req);
    }

    /**
     * 406은 Accept가 JSON을 허용하지 않는 경우라 ResponseEntity로 돌려주면 메시지 변환기가 다시 406을 낸다.
     * 그래서 응답에 application/json 본문을 직접 쓴다.
     */
    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    void notAcceptable(HttpMediaTypeNotAcceptableException e, HttpServletRequest req, HttpServletResponse res) throws IOException {
        ApiErrorCode code = ApiErrorCode.NOT_ACCEPTABLE;
        res.setStatus(code.httpStatus());
        e.getHeaders().forEach((name, values) -> values.forEach(v -> res.addHeader(name, v)));
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.getOutputStream().write(JSON.writeValueAsBytes(
                ApiError.of(code, code.name(), null, Map.of(), RequestIdFilter.current(req))));
        res.flushBuffer();
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<?> other(Exception e, HttpServletRequest req) {
        if (e instanceof ErrorResponse er && er.getStatusCode().value() == 400) {
            return validation(null, req);
        }
        if (e instanceof ErrorResponse er && er.getStatusCode().is4xxClientError()) {
            return ResponseEntity.status(er.getStatusCode()).headers(er.getHeaders()).body(er.getBody());
        }
        log.error("Unhandled exception request_id={}", RequestIdFilter.current(req), e);
        return body(ApiErrorCode.INTERNAL_ERROR, ApiErrorCode.INTERNAL_ERROR.name(), null, Map.of(), req);
    }

    private static ResponseEntity<ApiError> framework(ApiErrorCode code, Exception e, HttpServletRequest req) {
        HttpHeaders headers = e instanceof ErrorResponse er ? er.getHeaders() : HttpHeaders.EMPTY;
        return ResponseEntity.status(HttpStatus.valueOf(code.httpStatus()))
                .headers(headers)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiError.of(code, code.name(), null, Map.of(), RequestIdFilter.current(req)));
    }

    private static ResponseEntity<ApiError> validation(String field, HttpServletRequest req) {
        return body(ApiErrorCode.VALIDATION_ERROR, ApiErrorCode.VALIDATION_ERROR.name(), field, Map.of(), req);
    }

    private static ResponseEntity<ApiError> violations(List<FieldMessage> errors, HttpServletRequest req) {
        errors.sort(Comparator.comparing(FieldMessage::field, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(FieldMessage::message, Comparator.nullsLast(Comparator.naturalOrder())));
        List<Map<String, Object>> list = new ArrayList<>();
        for (FieldMessage fm : errors) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("field", fm.field());
            m.put("message", fm.message() == null ? "invalid" : fm.message());
            list.add(m);
        }
        String first = errors.isEmpty() ? null : errors.get(0).field();
        return body(ApiErrorCode.VALIDATION_ERROR, ApiErrorCode.VALIDATION_ERROR.name(), first, Map.of("errors", list), req);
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

    record FieldMessage(String field, String message) { }

    private static final PropertyNamingStrategies.NamingBase SNAKE =
            (PropertyNamingStrategies.NamingBase) PropertyNamingStrategies.SNAKE_CASE;

    /** Jackson SnakeCaseStrategy와 같은 변환(translate는 protected라 공개 메서드로 부른다). */
    private static String snake(String name) { return SNAKE.nameForField(null, null, name); }

    private static FieldMessage fromObjectError(ObjectError oe, String base) {
        String field = oe instanceof FieldError fe ? join(base, snakePath(fe.getField())) : (base.isEmpty() ? null : base);
        return new FieldMessage(field, oe.getDefaultMessage());
    }

    /** Java 속성 경로 "operatingSchedule.daysOfWeek[0]" → JSON 경로 "operating_schedule.days_of_week[0]". 공개 API JSON은 전부 snake_case다. */
    static String snakePath(String javaPath) {
        if (javaPath == null || javaPath.isEmpty()) return javaPath;
        StringBuilder sb = new StringBuilder();
        for (String seg : javaPath.split("\\.")) {
            int b = seg.indexOf('[');
            String name = b < 0 ? seg : seg.substring(0, b), rest = b < 0 ? "" : seg.substring(b);
            if (!sb.isEmpty()) sb.append('.');
            sb.append(snake(name)).append(rest);
        }
        return sb.toString();
    }

    /** @RequestHeader·@RequestParam·@PathVariable에 적힌 이름. 없으면 Java 파라미터 이름. */
    static String paramName(MethodParameter p) {
        RequestHeader h = p.getParameterAnnotation(RequestHeader.class);
        if (h != null) return firstNonEmpty(h.name(), h.value(), p.getParameterName());
        RequestParam q = p.getParameterAnnotation(RequestParam.class);
        if (q != null) return firstNonEmpty(q.name(), q.value(), p.getParameterName());
        PathVariable v = p.getParameterAnnotation(PathVariable.class);
        if (v != null) return firstNonEmpty(v.name(), v.value(), p.getParameterName());
        return isBody(p) ? null : snake(p.getParameterName());
    }

    private static boolean isBody(MethodParameter p) { return p.hasParameterAnnotation(RequestBody.class); }

    /** ConstraintViolation 경로(메서드.파라미터.속성...)를 응답 field로. 파라미터는 어노테이션 이름으로 바꾼다. */
    static String pathOf(ConstraintViolation<?> v) {
        Class<?> type = ClassUtils.getUserClass(v.getRootBeanClass());
        Method method = null;
        StringBuilder sb = new StringBuilder();
        for (Path.Node n : v.getPropertyPath()) {
            switch (n.getKind()) {
                case METHOD -> {
                    Path.MethodNode m = n.as(Path.MethodNode.class);
                    method = ReflectionUtils.findMethod(type, m.getName(), m.getParameterTypes().toArray(Class<?>[]::new));
                }
                case PARAMETER -> {
                    int i = n.as(Path.ParameterNode.class).getParameterIndex();
                    String name = method == null ? n.getName() : paramName(new MethodParameter(method, i));
                    if (name != null) sb.append(name);
                }
                case RETURN_VALUE, CROSS_PARAMETER -> { }
                default -> {
                    if (n.isInIterable()) sb.append(container(n.getIndex(), n.getKey()));
                    String name = n.getName();
                    if (name != null && !name.startsWith("<")) {
                        if (!sb.isEmpty()) sb.append('.');
                        sb.append(snake(name));
                    }
                }
            }
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    private static String container(Integer index, Object key) {
        if (index != null) return "[" + index + "]";
        if (key != null) return "[" + key + "]";
        return "";
    }

    private static String join(String base, String tail) {
        if (base == null || base.isEmpty()) return tail == null || tail.isEmpty() ? null : tail;
        if (tail == null || tail.isEmpty()) return base;
        return tail.startsWith("[") ? base + tail : base + "." + tail;
    }

    private static String firstNonEmpty(String... values) {
        for (String s : values) if (s != null && !s.isEmpty()) return s;
        return null;
    }
}
