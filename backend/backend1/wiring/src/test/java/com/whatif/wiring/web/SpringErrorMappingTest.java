package com.whatif.wiring.web;

import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import tools.jackson.databind.JsonNode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * B2 리뷰 재현: Spring 기본 예외가 problem+json(request_id 없음)으로 나가던 문제.
 * 모든 경우 400 + application/json + 공통 ApiError(VALIDATION_ERROR) + 본문 request_id = 헤더 X-Request-Id.
 */
@WebMvcTest
class SpringErrorMappingTest {
    private static final List<String> PROBLEM_KEYS = List.of("type", "title", "instance", "detail");

    @Autowired MockMvc mvc;

    /** 7자, 허용 안 되는 문자(공백·!), 101자. */
    static List<String> badKeys() { return List.of("abcdefg", "abc def!", "a".repeat(101)); }

    @Test
    void missingIdempotencyKeyHeader() throws Exception {
        JsonNode e = error400(post("/api/test/v/idem"), MissingRequestHeaderException.class);
        assertEquals("Idempotency-Key", e.get("field").asString());
    }

    @ParameterizedTest(name = "[{index}] Idempotency-Key 형식 위반")
    @MethodSource("badKeys")
    void idempotencyKeyFormatViolation_mvcMethodValidation(String key) throws Exception {
        JsonNode e = error400(post("/api/test/v/idem").header("Idempotency-Key", key), HandlerMethodValidationException.class);
        assertEquals("Idempotency-Key", e.get("field").asString());
        assertEquals("Idempotency-Key", e.at("/details/errors/0/field").asString());
    }

    @ParameterizedTest(name = "[{index}] Idempotency-Key 형식 위반(@Validated)")
    @MethodSource("badKeys")
    void idempotencyKeyFormatViolation_validatedController(String key) throws Exception {
        JsonNode e = error400(post("/api/test/v/aop/idem").header("Idempotency-Key", key), ConstraintViolationException.class);
        assertEquals("Idempotency-Key", e.get("field").asString());
    }

    @Test
    void validIdempotencyKeyPasses() throws Exception {
        assertEquals(200, mvc.perform(post("/api/test/v/idem").header("Idempotency-Key", "Key_0001-a")).andReturn().getResponse().getStatus());
        assertEquals(200, mvc.perform(post("/api/test/v/aop/idem").header("Idempotency-Key", "Key_0001-a")).andReturn().getResponse().getStatus());
    }

    @Test
    void validBodyErrorsUseSnakeCasePathsAndListAll() throws Exception {
        JsonNode e = error400(post("/api/test/v/body").contentType(MediaType.APPLICATION_JSON)
                .content("{\"program_name\":\" \",\"operating_schedule\":{\"days_of_week\":[],\"start_time\":\"10:00\"}}"),
                MethodArgumentNotValidException.class);
        assertEquals("operating_schedule.days_of_week", e.get("field").asString());
        JsonNode errors = e.at("/details/errors");
        assertEquals(2, errors.size(), errors.toString());
        assertEquals("operating_schedule.days_of_week", errors.get(0).get("field").asString());
        assertEquals("program_name", errors.get(1).get("field").asString());
        for (JsonNode x : errors) assertFalse(x.get("message").asString().isEmpty());
    }

    @Test
    void queryParamMissingTypeMismatchAndConstraint() throws Exception {
        assertEquals("page_size", error400(get("/api/test/v/query"),
                MissingServletRequestParameterException.class).get("field").asString());
        assertEquals("page_size", error400(get("/api/test/v/query").param("page_size", "abc"),
                MethodArgumentTypeMismatchException.class).get("field").asString());
        assertEquals("page_size", error400(get("/api/test/v/query").param("page_size", "0"),
                HandlerMethodValidationException.class).get("field").asString());
    }

    @Test
    void otherSpring400IsValidationError() throws Exception {
        JsonNode e = error400(get("/api/test/v/plain400"), ErrorResponseException.class);
        assertTrue(e.get("field").isNull());
    }

    /** 400 + application/json + 공통 형식 + request_id = 헤더, problem+json 키 없음. error 객체를 돌려준다. */
    private JsonNode error400(RequestBuilder rb, Class<? extends Exception> expected) throws Exception {
        MvcResult r = mvc.perform(rb).andReturn();
        assertEquals(expected, r.getResolvedException() == null ? null : r.getResolvedException().getClass());
        String raw = r.getResponse().getContentAsString();
        assertEquals(400, r.getResponse().getStatus(), raw);
        assertTrue(MediaType.APPLICATION_JSON.isCompatibleWith(MediaType.parseMediaType(r.getResponse().getContentType())),
                r.getResponse().getContentType());
        assertFalse(r.getResponse().getContentType().contains("problem"), r.getResponse().getContentType());
        JsonNode body = Examples.parse(raw);
        ApiErrorResponseTest.assertErrorSchema(body);
        for (String k : PROBLEM_KEYS) {
            assertFalse(body.has(k), k + " in " + raw);
            assertFalse(body.get("error").has(k), k + " in " + raw);
        }
        JsonNode e = body.get("error");
        assertEquals("VALIDATION_ERROR", e.get("code").asString());
        assertEquals(r.getResponse().getHeader("X-Request-Id"), e.get("request_id").asString());
        return e;
    }
}
