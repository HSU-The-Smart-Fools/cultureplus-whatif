package com.whatif.wiring;

import com.whatif.aiclient.api.AiResultValidator;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.common.hash.CanonicalHasher;
import com.whatif.facility.api.FacilityCatalogGateway;
import com.whatif.facility.catalog.FacilityCatalog;
import com.whatif.scenario.api.ScenarioValidator;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
}
