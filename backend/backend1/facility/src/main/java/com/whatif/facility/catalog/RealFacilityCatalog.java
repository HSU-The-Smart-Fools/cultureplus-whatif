package com.whatif.facility.catalog;

import java.util.HashSet;
import java.util.List;

/** Only records supplied by a locally verified deployment manifest; no synthetic/default REAL coverage. */
public final class RealFacilityCatalog implements FacilityCatalog {
    public static final String COVERAGE_REASON = "OFFICIAL_ATTENDANCE_COVERAGE_NOT_EXPOSED";
    private final List<FacilityRecord> records;

    public RealFacilityCatalog(List<FacilityRecord> records) {
        this.records = List.copyOf(records);
        var ids = new HashSet<String>();
        for (var record : records) {
            if (!ids.add(record.snapshot().facilityId())) throw new IllegalArgumentException("Duplicate REAL facility");
        }
    }
    @Override public List<FacilityRecord> all() { return records; }
}
