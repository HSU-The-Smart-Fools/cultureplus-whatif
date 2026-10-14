package com.whatif.wiring.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import java.util.Iterator;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@WebMvcTest
class ApiErrorResponseTest {
    @Autowired MockMvc mvc;

    @ParameterizedTest(name = "{0} → examples/{2}")
    @CsvSource({
            "RESULT_NOT_READY, 409, 19_error_result_not_ready.json",
            "UNSUPPORTED_FACILITY, 422, 20_error_unsupported_facility.json",
            "IDEMPOTENCY_CONFLICT, 409, 22_error_idempotency_conflict.json"})
    void sameAsExamplesIncludingErrorWrapper(String code, int status, String example) throws Exception {
        MvcResult r = mvc.perform(get("/api/test/throw/" + code).header("X-Request-Id", "REQ_DEMO_001")).andReturn();
        assertEquals(status, r.getResponse().getStatus());
        assertEquals(Examples.read(example), Examples.parse(r.getResponse().getContentAsString()));
        assertEquals("REQ_DEMO_001", r.getResponse().getHeader("X-Request-Id"));
    }

    @Test
    void facilityNotFoundIs404WithErrorSchema() throws Exception {
        JsonNode body = call(get("/api/test/throw/FACILITY_NOT_FOUND"), 404);
        assertErrorSchema(body);
        assertEquals("FACILITY_NOT_FOUND", body.get("error").get("code").asString());
    }

    @Test
    void detailsCarryIssuesForB2() throws Exception {
        JsonNode body = call(get("/api/test/issues"), 422);
        assertErrorSchema(body);
        assertEquals("NO_OPERATING_DAY", body.at("/error/details/issues/0/code").asString());
    }

    @Test
    void generatedRequestIdMatchesHeaderWhenMissing() throws Exception {
        MvcResult r = mvc.perform(get("/api/test/throw/RESULT_NOT_READY")).andReturn();
        String header = r.getResponse().getHeader("X-Request-Id");
        assertTrue(header.matches("^REQ_[0-9A-F]{32}$"), header);
        assertEquals(header, Examples.parse(r.getResponse().getContentAsString()).at("/error/request_id").asString());
    }

    @Test
    void unsafeIncomingRequestIdIsReplaced() throws Exception {
        MvcResult r = mvc.perform(get("/api/test/ok").header("X-Request-Id", "bad id!<script>")).andReturn();
        assertEquals(200, r.getResponse().getStatus());
        assertTrue(r.getResponse().getHeader("X-Request-Id").startsWith("REQ_"));
    }

    @Test
    void successResponseAlsoHasRequestIdHeader() throws Exception {
        MvcResult r = mvc.perform(get("/api/test/ok").header("X-Request-Id", "abc-123_X")).andReturn();
        assertEquals("abc-123_X", r.getResponse().getHeader("X-Request-Id"));
    }

    @Test
    void malformedJsonIs400() throws Exception {
        JsonNode body = call(post("/api/test/body").contentType(MediaType.APPLICATION_JSON).content("{\"name\":"), 400);
        assertErrorSchema(body);
        assertEquals("VALIDATION_ERROR", body.at("/error/code").asString());
    }

    @Test
    void wrongBodyTypeIs400WithField() throws Exception {
        JsonNode body = call(post("/api/test/body").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"a\",\"count\":\"many\"}"), 400);
        assertErrorSchema(body);
        assertEquals("count", body.at("/error/field").asString());
    }

    @Test
    void badAndMissingQueryParamAre400() throws Exception {
        assertEquals("n", call(get("/api/test/param").param("n", "abc"), 400).at("/error/field").asString());
        assertEquals("n", call(get("/api/test/param"), 400).at("/error/field").asString());
    }

    @Test
    void unexpectedExceptionIs500WithoutLeakingMessage() throws Exception {
        MvcResult r = mvc.perform(get("/api/test/boom")).andReturn();
        assertEquals(500, r.getResponse().getStatus());
        String raw = r.getResponse().getContentAsString();
        assertFalse(raw.contains("secret-xyz-internal"), raw);
        JsonNode body = Examples.parse(raw);
        assertErrorSchema(body);
        assertEquals("INTERNAL_ERROR", body.at("/error/code").asString());
    }

    private JsonNode call(org.springframework.test.web.servlet.RequestBuilder rb, int status) throws Exception {
        MvcResult r = mvc.perform(rb).andReturn();
        assertEquals(status, r.getResponse().getStatus(), r.getResponse().getContentAsString());
        assertEquals(r.getResponse().getHeader("X-Request-Id"),
                Examples.parse(r.getResponse().getContentAsString()).at("/error/request_id").asString());
        return Examples.parse(r.getResponse().getContentAsString());
    }

    /** openapi ApiError(additionalProperties:false)·ErrorDetail required 5개와 키 집합이 같다. */
    static void assertErrorSchema(JsonNode body) {
        assertEquals(Set.of("error"), names(body));
        JsonNode e = body.get("error");
        assertEquals(Set.of("code", "message", "field", "details", "request_id"), names(e));
        assertTrue(e.get("code").isString() && e.get("message").isString());
        assertTrue(e.get("field").isNull() || e.get("field").isString());
        assertTrue(e.get("details").isObject());
        assertFalse(e.get("request_id").asString().isEmpty());
    }

    private static Set<String> names(JsonNode n) {
        Set<String> s = new TreeSet<>();
        for (Iterator<String> it = n.propertyNames().iterator(); it.hasNext(); ) s.add(it.next());
        return s;
    }
}
