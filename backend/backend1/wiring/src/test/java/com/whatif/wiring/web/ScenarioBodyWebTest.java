package com.whatif.wiring.web;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** ScenarioInput을 @RequestBody로 받을 때: 생략 200, 명시적 null·모르는 키 400 VALIDATION_ERROR(field 포함). */
class ScenarioBodyWebTest {

    static ObjectNode example06() { return (ObjectNode) Examples.read("06_simulation_request.json"); }

    static MvcResult send(MockMvc mvc, JsonNode body) throws Exception {
        return mvc.perform(post("/api/test/scenario").contentType(MediaType.APPLICATION_JSON).content(body.toString())).andReturn();
    }

    @Nested
    @WebMvcTest
    @Import(JacksonStrictConfig.class)
    class Strict {
        @Autowired MockMvc mvc;

        @Test
        void example06Is200() throws Exception {
            MvcResult r = send(mvc, example06());
            assertEquals(200, r.getResponse().getStatus(), r.getResponse().getContentAsString());
            assertEquals(0, Examples.parse(r.getResponse().getContentAsString()).get("format_errors").asInt());
        }

        @Test
        void omittedFeeAndTargetAudienceIs200() throws Exception {
            ObjectNode n = example06();
            n.remove("fee");
            n.remove("target_audience");
            assertEquals(200, send(mvc, n).getResponse().getStatus());
        }

        @Test
        void indoorOutdoorNullIs200() throws Exception {
            ObjectNode n = example06();
            n.putNull("indoor_outdoor");
            assertEquals(200, send(mvc, n).getResponse().getStatus());
        }

        @ParameterizedTest(name = "{0}:null → 400 field={1}")
        @CsvSource({"fee, fee", "target_audience, target_audience", "confirmed_attributes, confirmed_attributes", "plan_id, plan_id", "plan_version, plan_version"})
        void explicitNullIs400(String key, String field) throws Exception {
            ObjectNode n = example06();
            n.putNull(key);
            assertValidation(send(mvc, n), field);
        }

        @ParameterizedTest(name = "{0}.{1}:null → 400")
        @CsvSource({"operating_schedule, closed_dates", "fee, fee_basis"})
        void nestedExplicitNullIs400(String parent, String key) throws Exception {
            ObjectNode n = example06();
            ((ObjectNode) n.get(parent)).putNull(key);
            assertValidation(send(mvc, n), parent + "." + key);
        }

        @Test
        void year2026StartDateIsNotFormatError() throws Exception {
            ObjectNode n = example06();
            n.put("start_date", "2026-11-16");
            MvcResult r = send(mvc, n);
            assertEquals(200, r.getResponse().getStatus());
            assertEquals(0, Examples.parse(r.getResponse().getContentAsString()).get("format_errors").asInt());
        }

        @Test
        void numericFeeIs200() throws Exception {
            ObjectNode n = example06();
            ((ObjectNode) n.get("fee")).put("adult_fee_krw", 5000);
            assertEquals(200, send(mvc, n).getResponse().getStatus());
        }

        @Test
        void stringFeeIs400() throws Exception {   // "5000" → 숫자 강제 변환 금지
            ObjectNode n = example06();
            ((ObjectNode) n.get("fee")).put("adult_fee_krw", "5000");
            assertValidation(send(mvc, n), "fee.adult_fee_krw");
        }

        @Test
        void stringPlanVersionIs400() throws Exception {
            ObjectNode n = example06();
            n.put("plan_id", "PLAN_X").put("plan_version", "1");
            assertValidation(send(mvc, n), "plan_version");
        }

        @Test
        void numberAsProgramNameIs400() throws Exception {
            ObjectNode n = example06();
            n.put("program_name", 123);
            assertValidation(send(mvc, n), "program_name");
        }

        @Test
        void unknownTopLevelKeyIs400() throws Exception {
            ObjectNode n = example06();
            n.put("data_mode", "REAL");
            assertValidation(send(mvc, n), "data_mode");
        }

        @Test
        void unknownNestedKeyIs400() throws Exception {
            ObjectNode n = example06();
            ((ObjectNode) n.get("fee")).put("discount", 10);
            assertValidation(send(mvc, n), "fee.discount");
        }
    }

    /** 근거: JacksonStrictConfig가 없으면 Spring Boot 기본값은 모르는 키를 조용히 무시하고 "5000"을 숫자로 바꿔 받는다. */
    @Nested
    @WebMvcTest
    class BootDefaultWithoutStrictConfig {
        @Autowired MockMvc mvc;

        @Test
        void unknownKeyIsSilentlyIgnored() throws Exception {
            ObjectNode n = example06();
            n.put("data_mode", "REAL");
            assertEquals(200, send(mvc, n).getResponse().getStatus());
        }

        @Test
        void stringNumberIsSilentlyCoerced() throws Exception {   // Boot 기본값은 "5000" → 5000으로 받아 준다
            ObjectNode n = example06();
            ((ObjectNode) n.get("fee")).put("adult_fee_krw", "5000");
            assertEquals(200, send(mvc, n).getResponse().getStatus());
        }
    }

    static void assertValidation(MvcResult r, String field) throws Exception {
        assertEquals(400, r.getResponse().getStatus(), r.getResponse().getContentAsString());
        JsonNode body = Examples.parse(r.getResponse().getContentAsString());
        ApiErrorResponseTest.assertErrorSchema(body);
        assertEquals("VALIDATION_ERROR", body.at("/error/code").asString());
        assertEquals(field, body.at("/error/field").asString());
    }
}
