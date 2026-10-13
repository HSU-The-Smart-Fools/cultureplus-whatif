package com.whatif.facility.api;

import java.util.Optional;

/**
 * [인터페이스 1/5] Backend2가 시설을 확인하는 유일한 통로 (B2 → B1).
 * - empty: 등록되지 않은 시설 → B2는 404 FACILITY_NOT_FOUND
 * - supported=false: 등록됐지만 B1 승인 미지원 → P05 valid=false / P06 422 UNSUPPORTED_FACILITY
 * B2 테이블은 facility 테이블에 FK를 걸지 않고 이 인터페이스로만 확인한다.
 */
public interface FacilityCatalogGateway {
    Optional<FacilitySnapshot> findById(String facilityId);
}
