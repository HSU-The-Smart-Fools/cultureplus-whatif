package com.whatif.wiring;

import com.whatif.aiclient.api.AiResultValidator;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.common.hash.CanonicalHasher;
import com.whatif.facility.api.FacilityCatalogGateway;
import com.whatif.facility.catalog.FacilityCatalog;
import com.whatif.facility.jdbc.JdbcFacilityCatalog;
import com.whatif.facility.jdbc.JdbcFacilityCatalogGateway;
import com.whatif.facility.stub.InMemoryFacilityCatalog;
import com.whatif.facility.stub.InMemoryFacilityCatalogGateway;
import com.whatif.scenario.api.ScenarioValidator;
import com.whatif.aiclient.http.HttpInternalAiClient;
import com.whatif.aiclient.stub.FixtureInternalAiClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

import javax.sql.DataSource;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** B2가 인터페이스 타입으로 주입받을 때 각 타입의 Bean이 정확히 하나다. */
class B1BeansTest {
    @Test
    void eachInterfaceHasExactlyOneBean() {
        try (var ctx = new AnnotationConfigApplicationContext(B1Beans.class)) {
            for (Class<?> t : new Class<?>[]{FacilityCatalogGateway.class, ScenarioValidator.class, CanonicalHasher.class,
                    InternalAiClient.class, AiResultValidator.class, FacilityCatalog.class}) {
                assertEquals(1, ctx.getBeanNamesForType(t).length, t.getSimpleName());
            }
            FacilityCatalogGateway gw = ctx.getBean(FacilityCatalogGateway.class);
            assertTrue(gw.findById("FAC_DEMO_001").orElseThrow().supported());
            assertTrue(gw.findById("NOPE").isEmpty());
        }
    }

    static AnnotationConfigApplicationContext context(Map<String, Object> props) {
        var ctx = new AnnotationConfigApplicationContext();
        ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", props));
        ctx.register(B1Beans.class);
        ctx.refresh();
        return ctx;
    }

    static Throwable rootCause(Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        return t;
    }

    @Test
    @DisplayName("[10] whatif.ai.client 기본값은 fixture")
    void defaultClientIsFixture() {
        try (var ctx = context(Map.of())) {
            assertInstanceOf(FixtureInternalAiClient.class, ctx.getBean(InternalAiClient.class));
        }
        try (var ctx = context(Map.of("whatif.ai.client", "fixture"))) {
            assertInstanceOf(FixtureInternalAiClient.class, ctx.getBean(InternalAiClient.class));
        }
    }

    @Test
    @DisplayName("[10] http: base-url·키·facility.yml 형식(2s) timeout으로 HttpInternalAiClient를 만들고 toString에 키가 없다")
    void httpClientSelected() {
        try (var ctx = context(Map.of("whatif.ai.client", "http", "whatif.ai.base-url", "http://ai:8000",
                "whatif.ai.internal-api-key", "k-SECRET-1", "whatif.ai.connect-timeout", "2s", "whatif.ai.read-timeout", "5s",
                "whatif.ai.structure-read-timeout", "30s"))) {
            InternalAiClient c = ctx.getBean(InternalAiClient.class);
            assertInstanceOf(HttpInternalAiClient.class, c);
            assertTrue(c.toString().contains("readTimeout=PT5S") && c.toString().contains("structureReadTimeout=PT30S"), c.toString());
            assertFalse(c.toString().contains("k-SECRET-1"));
        }
    }

    @Test
    @DisplayName("[10] 모르는 client 값, http인데 빈 키·빈 base-url이면 기동 실패")
    void invalidSelectionFailsStartup() {
        Throwable e = assertThrows(BeanCreationException.class, () -> context(Map.of("whatif.ai.client", "htp")));
        assertInstanceOf(IllegalStateException.class, rootCause(e));
        e = assertThrows(BeanCreationException.class, () -> context(Map.of("whatif.ai.client", "http",
                "whatif.ai.base-url", "http://ai:8000", "whatif.ai.internal-api-key", "")));
        assertInstanceOf(IllegalArgumentException.class, rootCause(e));
        assertTrue(rootCause(e).getMessage().contains("AI_INTERNAL_API_KEY"));
        e = assertThrows(BeanCreationException.class, () -> context(Map.of("whatif.ai.client", "http",
                "whatif.ai.base-url", "http://ai:8000")));
        assertInstanceOf(IllegalArgumentException.class, rootCause(e));
        e = assertThrows(BeanCreationException.class, () -> context(Map.of("whatif.ai.client", "http",
                "whatif.ai.base-url", "", "whatif.ai.internal-api-key", "k")));
        assertInstanceOf(IllegalStateException.class, rootCause(e));
    }

    @Test
    @DisplayName("whatif.facility.gateway 기본값·memory는 InMemory, facility.yml 기본값도 memory")
    void facilityGatewayDefaultIsMemory() throws Exception {
        for (Map<String, Object> props : List.<Map<String, Object>>of(Map.of(), Map.of("whatif.facility.gateway", "memory"))) {
            try (var ctx = context(props)) {
                assertInstanceOf(InMemoryFacilityCatalog.class, ctx.getBean(FacilityCatalog.class));
                assertInstanceOf(InMemoryFacilityCatalogGateway.class, ctx.getBean(FacilityCatalogGateway.class));
            }
        }
        try (InputStream in = new ClassPathResource("facility.yml").getInputStream()) {
            assertTrue(new String(in.readAllBytes(), StandardCharsets.UTF_8).contains("gateway: ${WHATIF_FACILITY_GATEWAY:memory}"));
        }
    }

    @Test
    @DisplayName("whatif.facility.gateway=jdbc + DataSource → Jdbc 구현 (생성만, DB 접속 없음)")
    void facilityGatewayJdbcSelected() {
        var ctx = new AnnotationConfigApplicationContext();
        ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of("whatif.facility.gateway", "jdbc")));
        ctx.registerBean(DataSource.class, () -> new SimpleDriverDataSource());
        ctx.register(B1Beans.class);
        ctx.refresh();
        try (ctx) {
            assertInstanceOf(JdbcFacilityCatalog.class, ctx.getBean(FacilityCatalog.class));
            assertInstanceOf(JdbcFacilityCatalogGateway.class, ctx.getBean(FacilityCatalogGateway.class));
            assertEquals(1, ctx.getBeanNamesForType(FacilityCatalogGateway.class).length);
        }
    }

    @Test
    @DisplayName("모르는 gateway 값, jdbc인데 DataSource 없음 → 기동 실패")
    void invalidFacilityGatewayFailsStartup() {
        Throwable e = assertThrows(BeanCreationException.class, () -> context(Map.of("whatif.facility.gateway", "jpa")));
        assertInstanceOf(IllegalStateException.class, rootCause(e));
        e = assertThrows(BeanCreationException.class, () -> context(Map.of("whatif.facility.gateway", "jdbc")));
        assertInstanceOf(IllegalStateException.class, rootCause(e));
        assertTrue(rootCause(e).getMessage().contains("DataSource"));
    }
}
