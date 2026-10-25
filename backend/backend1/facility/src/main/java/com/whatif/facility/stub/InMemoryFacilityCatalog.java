package com.whatif.facility.stub;

import com.whatif.common.IndoorOutdoor;
import com.whatif.facility.api.FacilitySnapshot;
import com.whatif.facility.api.FacilityType;
import com.whatif.facility.catalog.Coverage;
import com.whatif.facility.catalog.FacilityCatalog;
import com.whatif.facility.catalog.FacilityRecord;

import java.util.List;

/** STUB: MOCK 시설 FAC_DEMO_001만 (examples/02·03). MOCK은 실제 coverage가 없다 → Coverage.mockNone(). whatif.facility.gateway=memory(기본)일 때 쓴다. jdbc 구현이 있어도 테스트 대역으로 남긴다. */
public final class InMemoryFacilityCatalog implements FacilityCatalog {
    private static final List<FacilityRecord> DATA = List.of(
            new FacilityRecord(
                    new FacilitySnapshot("FAC_DEMO_001", "가상 데모 문화전시관", FacilityType.EXHIBITION_HALL,
                            "DEMO", null, null, null, IndoorOutdoor.INDOOR, true),
                    List.of(), Coverage.mockNone()));

    @Override
    public List<FacilityRecord> all() { return DATA; }
}
