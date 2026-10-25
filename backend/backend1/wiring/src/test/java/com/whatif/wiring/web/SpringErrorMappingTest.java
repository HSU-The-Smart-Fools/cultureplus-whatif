package com.whatif.wiring.web;

import com.whatif.facility.catalog.FacilityCatalog;
import com.whatif.facility.stub.InMemoryFacilityCatalog;
import com.whatif.facility.web.FacilityController;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import tools.jackson.databind.JsonNode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * B2 리뷰 재현: Spring 기본 예외가 problem+json(request_id 없음)으로 나가던 문제.
 * 400은 application/json + 공통 ApiError(VALIDATION_ERROR) + 본문 request_id = 헤더 X-Request-Id.
 * 프레임워크 404/405/406/415도 같은 형식(CONTRACT 8장 "프레임워크 기본 오류도 공통 ApiError로", 1.3.1).
 * 실제 P03 컨트롤러를 올려 FACILITY_NOT_FOUND(리소스 없음)와 ROUTE_NOT_FOUND(경로 없음)를 구분한다.
 */
@WebMvcTest
@Import(FacilityController.class)
class SpringErrorMappingTest {
    @TestConfiguration
    static class Catalog {
        @Bean FacilityCatalog facilityCatalog() { return new InMemoryFacilityCatalog(); }
    }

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

    // ---------- 프레임워크 오류 404/405/406/415 (1.3.1) ----------

    @Test
    void unknownFacilityIsFacilityNotFoundNotRouteNotFound() throws Exception {
        MvcResult r = mvc.perform(get("/api/v1/facilities/FAC_NOPE_999").header("X-Request-Id", "REQ_T_FAC404")).andReturn();
        assertEquals(404, r.getResponse().getStatus());
        JsonNode e = errorBody(r, "FAC_NOPE_999");
        assertEquals("FACILITY_NOT_FOUND", e.get("code").asString());
        assertEquals("facility_id", e.get("field").asString());
    }

    @Test
    void unknownApiPathIsRouteNotFound() throws Exception {
        JsonNode e = framework(get("/api/v1/nope/route"), 404, "ROUTE_NOT_FOUND", NoResourceFoundException.class, "/api/v1/nope/route");
        assertTrue(e.get("field").isNull());
    }

    @Test
    void pathOutsideApiIsRouteNotFound() throws Exception {
        framework(get("/outside/api/x"), 404, "ROUTE_NOT_FOUND", NoResourceFoundException.class, "/outside/api/x");
    }

    @Test
    void methodNotAllowedKeepsAllowHeader() throws Exception {
        MvcResult r = perform(put("/api/v1/facilities/FAC_DEMO_001"), 405, "METHOD_NOT_ALLOWED",
                HttpRequestMethodNotSupportedException.class, "/api/v1/facilities/FAC_DEMO_001", "PUT");
        String allow = r.getResponse().getHeader("Allow");
        assertTrue(allow != null && allow.contains("GET"), "Allow=" + allow);
    }

    @Test
    void notAcceptableWritesJsonBody() throws Exception {
        framework(get("/api/v1/planner/options").accept(MediaType.TEXT_PLAIN), 406, "NOT_ACCEPTABLE",
                HttpMediaTypeNotAcceptableException.class, "/api/v1/planner/options", "text/plain");
    }

    @Test
    void unsupportedMediaType() throws Exception {
        framework(post("/api/test/body").contentType(MediaType.TEXT_PLAIN).content("name=x"), 415, "UNSUPPORTED_MEDIA_TYPE",
                HttpMediaTypeNotSupportedException.class, "/api/test/body", "text/plain", "POST");
    }

    /** 리소스 없음 오류도 Accept가 JSON을 허용하지 않을 때 JSON ApiError로 나간다(406으로 바뀌지 않음). */
    @Test
    void apiErrorIsJsonEvenWhenAcceptIsTextPlain() throws Exception {
        MvcResult r = mvc.perform(get("/api/v1/facilities/FAC_NOPE_999").accept(MediaType.TEXT_PLAIN)).andReturn();
        assertEquals(404, r.getResponse().getStatus(), r.getResponse().getContentAsString());
        assertEquals("FACILITY_NOT_FOUND", errorBody(r).get("code").asString());
    }

    private JsonNode framework(RequestBuilder rb, int status, String code, Class<? extends Exception> expected,
                               String... forbidden) throws Exception {
        return errorBody(perform(rb, status, code, expected, forbidden), forbidden);
    }

    private MvcResult perform(RequestBuilder rb, int status, String code, Class<? extends Exception> expected,
                              String... forbidden) throws Exception {
        MvcResult r = mvc.perform(rb).andReturn();
        assertEquals(expected, r.getResolvedException() == null ? null : r.getResolvedException().getClass());
        assertEquals(status, r.getResponse().getStatus(), r.getResponse().getContentAsString());
        JsonNode e = errorBody(r, forbidden);
        assertEquals(code, e.get("code").asString());
        assertEquals(code, e.get("message").asString());
        return r;
    }

    /** application/json + ApiError 스키마 + request_id = 헤더 + problem 키 없음 + 본문에 경로·메서드·헤더 원문 없음. */
    private static JsonNode errorBody(MvcResult r, String... forbidden) throws Exception {
        String raw = r.getResponse().getContentAsString();
        String ct = r.getResponse().getContentType();
        assertTrue(ct != null && MediaType.APPLICATION_JSON.isCompatibleWith(MediaType.parseMediaType(ct)), ct);
        assertFalse(ct.contains("problem"), ct);
        JsonNode body = Examples.parse(raw);
        ApiErrorResponseTest.assertErrorSchema(body);
        for (String k : PROBLEM_KEYS) assertFalse(body.get("error").has(k), k + " in " + raw);
        for (String f : forbidden) assertFalse(raw.contains(f), f + " in " + raw);
        JsonNode e = body.get("error");
        assertEquals(r.getResponse().getHeader("X-Request-Id"), e.get("request_id").asString());
        return e;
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
