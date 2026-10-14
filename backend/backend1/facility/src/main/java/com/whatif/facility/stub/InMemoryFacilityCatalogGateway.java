package com.whatif.facility.stub;

import com.whatif.facility.api.FacilityCatalogGateway;
import com.whatif.facility.api.FacilitySnapshot;
import com.whatif.facility.catalog.FacilityCatalog;
import com.whatif.facility.catalog.FacilityRecord;

import java.util.Optional;

/**
 * STUB: FacilityCatalog를 B2용 Gateway로 감싼다. P02·P03과 B2가 같은 시설 데이터를 본다.
 * 이 클래스는 FacilityCatalog를 구현하지 않는다(B2가 Gateway를 타입으로 주입받을 때 Bean이 하나만 맞도록).
 */
public final class InMemoryFacilityCatalogGateway implements FacilityCatalogGateway {
    private final FacilityCatalog catalog;

    public InMemoryFacilityCatalogGateway() { this(new InMemoryFacilityCatalog()); }

    public InMemoryFacilityCatalogGateway(FacilityCatalog catalog) { this.catalog = catalog; }

    @Override
    public Optional<FacilitySnapshot> findById(String facilityId) {
        return catalog.find(facilityId).map(FacilityRecord::snapshot);
    }
}
