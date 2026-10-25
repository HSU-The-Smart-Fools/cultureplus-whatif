package com.whatif.facility.jdbc;

/** facility_master 행 값이 계약 밖이다. 데이터 오류라 공통 핸들러에서 500 INTERNAL_ERROR가 된다. */
public final class InvalidFacilityRowException extends IllegalStateException {
    public InvalidFacilityRowException(String facilityId, String column, String reason) {
        super("facility_master 행 오류: facility_id=" + facilityId + ", " + column + ": " + reason);
    }
}
