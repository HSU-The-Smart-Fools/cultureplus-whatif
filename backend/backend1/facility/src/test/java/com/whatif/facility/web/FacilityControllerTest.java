package com.whatif.facility.web;

import com.whatif.facility.catalog.FacilityCatalog;
import com.whatif.facility.stub.InMemoryFacilityCatalog;
import com.whatif.wiring.web.ApiExceptionHandler;
import com.whatif.wiring.web.RequestIdFilter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** P01~P03 응답이 examples 01~03과 같다(실제 MOCK stub 데이터 사용). */
@WebMvcTest(FacilityController.class)
@Import({ApiExceptionHandler.class, RequestIdFilter.class})
class FacilityControllerTest {
    @TestConfiguration
    static class Beans {
        @Bean FacilityCatalog facilityCatalog() { return new InMemoryFacilityCatalog(); }
    }

    @Autowired MockMvc mvc;

    @ParameterizedTest(name = "{0} == examples/{1}")
    @CsvSource({
            "/api/v1/planner/options, 01_options.json",
            "/api/v1/facilities, 02_facilities.json",
            "/api/v1/facilities/FAC_DEMO_001, 03_facility_detail.json"})
    void sameAsExamples(String url, String example) throws Exception {
        JsonNode body = ok(url);
        assertEquals(List.of(), JsonDiff.diff(JsonDiff.example(example), body));
    }

    @Test
    void p02PredictableTrueStillShowsSupportedDemo() throws Exception {
        assertEquals(JsonDiff.example("02_facilities.json"), ok("/api/v1/facilities?predictable=true&keyword=데모&facility_type=EXHIBITION_HALL&region=DEMO"));
    }

    @Test
    void p03UnknownFacilityIs404() throws Exception {
        MvcResult r = mvc.perform(get("/api/v1/facilities/NOPE")).andReturn();
        assertEquals(404, r.getResponse().getStatus());
        JsonNode e = JsonDiff.JSON.readTree(r.getResponse().getContentAsString()).get("error");
        assertEquals("FACILITY_NOT_FOUND", e.get("code").asString());
        assertEquals("facility_id", e.get("field").asString());
        assertEquals(r.getResponse().getHeader("X-Request-Id"), e.get("request_id").asString());
    }

    @ParameterizedTest(name = "400 {1}: {0}")
    @CsvSource({
            "/api/v1/facilities?facility_type=WRONG, facility_type",
            "/api/v1/facilities?predictable=maybe, predictable"})
    void p02BadQueryIs400(String url, String field) throws Exception {
        assertValidation(mvc.perform(get(url)).andReturn(), field);
    }

    @Test
    void p02KeywordOver100Is400() throws Exception {
        assertValidation(mvc.perform(get("/api/v1/facilities").param("keyword", "가".repeat(101))).andReturn(), "keyword");
    }

    @Test
    void p03IdOver100Is400() throws Exception {
        assertValidation(mvc.perform(get("/api/v1/facilities/" + "A".repeat(101))).andReturn(), "facility_id");
    }

    private JsonNode ok(String url) throws Exception {
        MvcResult r = mvc.perform(get(url)).andReturn();
        assertEquals(200, r.getResponse().getStatus(), r.getResponse().getContentAsString());
        return JsonDiff.JSON.readTree(r.getResponse().getContentAsString());
    }

    private static void assertValidation(MvcResult r, String field) throws Exception {
        assertEquals(400, r.getResponse().getStatus());
        JsonNode e = JsonDiff.JSON.readTree(r.getResponse().getContentAsString()).get("error");
        assertEquals("VALIDATION_ERROR", e.get("code").asString());
        assertEquals(field, e.get("field").asString());
    }
}
