package com.whatif.facility.stub;

import com.whatif.common.IndoorOutdoor;
import com.whatif.facility.api.FacilityCatalogGateway;
import com.whatif.facility.api.FacilitySnapshot;
import com.whatif.facility.api.FacilityType;

import java.util.Map;
import java.util.Optional;

/** STUB: MOCK 시설 FAC_DEMO_001만 반환 (examples/03). 10/13 DB 구현으로 교체. */
public final class InMemoryFacilityCatalogGateway implements FacilityCatalogGateway {
    private static final Map<String, FacilitySnapshot> DATA = Map.of(
            "FAC_DEMO_001",
            new FacilitySnapshot("FAC_DEMO_001", "가상 데모 문화전시관", FacilityType.EXHIBITION_HALL,
                    "DEMO", null, null, null, IndoorOutdoor.INDOOR, true));

    @Override
    public Optional<FacilitySnapshot> findById(String facilityId) {
        return Optional.ofNullable(DATA.get(facilityId));
    }
}
