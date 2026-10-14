package com.whatif.wiring.web;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * 회귀 방지: 루트 build.gradle의 '-parameters'가 빠지면 이름 없는 @PathVariable/@RequestParam이 500이 된다.
 * B2 컨트롤러도 같은 빌드 설정을 쓰므로 이 테스트를 남겨 둔다.
 */
@WebMvcTest
class ParametersFlagTest {
    @Autowired MockMvc mvc;

    @Test
    void unnamedPathVariableResolves200() throws Exception {
        MvcResult r = mvc.perform(get("/api/test/unnamed/FAC_DEMO_001")).andReturn();
        assertEquals(200, r.getResponse().getStatus(), r.getResponse().getContentAsString());
        assertEquals("FAC_DEMO_001", r.getResponse().getContentAsString());
    }

    @Test
    void unnamedPathVariableReaches404() throws Exception {
        MvcResult r = mvc.perform(get("/api/test/unnamed/NOPE")).andReturn();
        assertEquals(404, r.getResponse().getStatus(), r.getResponse().getContentAsString());
        assertEquals("FACILITY_NOT_FOUND", Examples.parse(r.getResponse().getContentAsString()).at("/error/code").asString());
    }
}
