package com.whatif.facility.stub;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 셀프체크 SC-03·04 이관. */
class InMemoryFacilityCatalogGatewayTest {
    final InMemoryFacilityCatalogGateway gateway = new InMemoryFacilityCatalogGateway();

    @Test
    @DisplayName("[SC-03] gateway returns FAC_DEMO_001 supported")
    void demoFacilitySupported() {
        assertTrue(gateway.findById("FAC_DEMO_001").orElseThrow().supported());
    }

    @Test
    @DisplayName("[SC-04] gateway empty for unknown facility (→404)")
    void unknownFacilityEmpty() {
        assertTrue(gateway.findById("NOPE").isEmpty());
    }
}
