package com.whatif.facility.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.whatif.common.DataMode;
import com.whatif.facility.catalog.Coverage;
import com.whatif.facility.catalog.FacilityRecord;
import com.whatif.facility.api.FacilitySnapshot;

import java.util.List;

/** P02·P03 응답 DTO. 키 이름·null 출력은 B2 전역 Jackson 설정과 상관없이 고정한다. */
final class FacilityResponses {
    private FacilityResponses() { }

    /** openapi Facility */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    @JsonPropertyOrder({"facility_id", "name", "facility_type", "region", "address", "lat", "lon", "indoor_outdoor"})
    record Facility(
            @JsonProperty("facility_id") String facilityId,
            @JsonProperty("name") String name,
            @JsonProperty("facility_type") String facilityType,
            @JsonProperty("region") String region,
            @JsonProperty("address") String address,
            @JsonProperty("lat") Double lat,
            @JsonProperty("lon") Double lon,
            @JsonProperty("indoor_outdoor") String indoorOutdoor) {

        static Facility of(FacilitySnapshot s) {
            return new Facility(s.facilityId(), s.name(), s.facilityType().name(), s.region(), s.address(),
                    s.lat(), s.lon(), s.indoorOutdoor() == null ? null : s.indoorOutdoor().name());
        }
    }

    /** openapi FacilitiesResponse (P02) */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    @JsonPropertyOrder({"facilities", "data_mode"})
    record Facilities(@JsonProperty("facilities") List<Facility> facilities, @JsonProperty("data_mode") DataMode dataMode) { }

    /** openapi FacilityDetail (P03) */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    @JsonPropertyOrder({"facility_id", "name", "facility_type", "region", "address", "lat", "lon", "indoor_outdoor",
            "aliases", "data_coverage", "supported", "data_mode"})
    record Detail(
            @JsonProperty("facility_id") String facilityId,
            @JsonProperty("name") String name,
            @JsonProperty("facility_type") String facilityType,
            @JsonProperty("region") String region,
            @JsonProperty("address") String address,
            @JsonProperty("lat") Double lat,
            @JsonProperty("lon") Double lon,
            @JsonProperty("indoor_outdoor") String indoorOutdoor,
            @JsonProperty("aliases") List<String> aliases,
            @JsonProperty("data_coverage") Coverage dataCoverage,
            @JsonProperty("supported") boolean supported,
            @JsonProperty("data_mode") DataMode dataMode) {

        static Detail of(FacilityRecord r, DataMode mode) {
            Facility f = Facility.of(r.snapshot());
            return new Detail(f.facilityId(), f.name(), f.facilityType(), f.region(), f.address(), f.lat(), f.lon(),
                    f.indoorOutdoor(), r.aliases(), r.coverage(), r.snapshot().supported(), mode);
        }
    }
}
