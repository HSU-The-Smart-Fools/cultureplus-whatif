package com.whatif.facility.api;

import com.whatif.common.IndoorOutdoor;

/**
 * B2가 결과의 plan.facility와 시설 snapshot에 저장하는 표시 정보 + B1 승인 지원 여부.
 * region/address/lat/lon/indoorOutdoor는 null 가능(계약 Facility 스키마).
 */
public record FacilitySnapshot(
        String facilityId,
        String name,
        FacilityType facilityType,
        String region,
        String address,
        Double lat,
        Double lon,
        IndoorOutdoor indoorOutdoor,
        boolean supported) {
}
