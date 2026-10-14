package com.whatif.wiring.web;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;

class CorsConfigTest {
    static final String FRONT = "http://localhost:5173";

    @Nested
    @WebMvcTest(properties = "whatif.cors.allowed-origins=" + FRONT + ", https://example.pages.dev")
    class Configured {
        @Autowired MockMvc mvc;

        @Test
        void allowedOriginPreflightPasses() throws Exception {
            MvcResult r = mvc.perform(preflight(FRONT)).andReturn();
            assertEquals(200, r.getResponse().getStatus());
            assertEquals(FRONT, r.getResponse().getHeader("Access-Control-Allow-Origin"));
            assertTrue(r.getResponse().getHeader("Access-Control-Allow-Headers").contains("Idempotency-Key"));
        }

        @Test
        void allowedOriginActualRequestExposesRequestId() throws Exception {
            MvcResult r = mvc.perform(get("/api/test/ok").header("Origin", FRONT)).andReturn();
            assertEquals(200, r.getResponse().getStatus());
            assertTrue(r.getResponse().getHeader("Access-Control-Expose-Headers").contains("X-Request-Id"));
        }

        @Test
        void otherOriginRejected() throws Exception {
            MvcResult r = mvc.perform(preflight("http://evil.example")).andReturn();
            assertEquals(403, r.getResponse().getStatus());
            assertNull(r.getResponse().getHeader("Access-Control-Allow-Origin"));
        }
    }

    @Nested
    @WebMvcTest
    class DefaultEmpty {
        @Autowired MockMvc mvc;

        @Test
        void everyCrossOriginRejectedByDefault() throws Exception {
            assertEquals(403, mvc.perform(preflight(FRONT)).andReturn().getResponse().getStatus());
            assertEquals(403, mvc.perform(get("/api/test/ok").header("Origin", FRONT)).andReturn().getResponse().getStatus());
        }

        @Test
        void sameOriginStillWorks() throws Exception {
            assertEquals(200, mvc.perform(get("/api/test/ok")).andReturn().getResponse().getStatus());
        }
    }

    static org.springframework.test.web.servlet.RequestBuilder preflight(String origin) {
        return options("/api/test/ok").header("Origin", origin)
                .header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", "Idempotency-Key");
    }
}
