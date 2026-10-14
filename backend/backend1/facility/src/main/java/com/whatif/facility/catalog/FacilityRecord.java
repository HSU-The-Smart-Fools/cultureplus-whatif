package com.whatif.facility.catalog;

import com.whatif.facility.api.FacilitySnapshot;

import java.util.List;
import java.util.Objects;

/** B1 내부 시설 행. Gateway가 B2에 주는 FacilitySnapshot에 P02·P03에만 필요한 aliases·coverage를 더한 것. */
public record FacilityRecord(FacilitySnapshot snapshot, List<String> aliases, Coverage coverage) {
    public FacilityRecord {
        Objects.requireNonNull(snapshot, "snapshot");
        aliases = aliases == null ? List.of() : List.copyOf(aliases);
        Objects.requireNonNull(coverage, "coverage");
    }
}
