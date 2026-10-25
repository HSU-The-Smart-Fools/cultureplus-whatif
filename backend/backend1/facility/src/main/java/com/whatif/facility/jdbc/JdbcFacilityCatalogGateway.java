package com.whatif.facility.jdbc;

import com.whatif.facility.api.FacilityCatalogGateway;
import com.whatif.facility.api.FacilitySnapshot;
import com.whatif.facility.catalog.FacilityRecord;

import java.util.Objects;
import java.util.Optional;

/**
 * B2용 Gateway(whatif.facility.gateway=jdbc). P03과 같은 쿼리·매퍼를 쓴다.
 * active=FALSE → empty(B2 404). 값이 계약 밖인 행 → InvalidFacilityRowException(500).
 * FacilityCatalog를 구현하지 않는다(B2가 Gateway를 타입으로 주입받을 때 Bean이 하나만 맞도록).
 */
public final class JdbcFacilityCatalogGateway implements FacilityCatalogGateway {
    private final JdbcFacilityCatalog catalog;

    public JdbcFacilityCatalogGateway(JdbcFacilityCatalog catalog) { this.catalog = Objects.requireNonNull(catalog, "catalog"); }

    @Override
    public Optional<FacilitySnapshot> findById(String facilityId) {
        return catalog.find(facilityId).map(FacilityRecord::snapshot);
    }
}
