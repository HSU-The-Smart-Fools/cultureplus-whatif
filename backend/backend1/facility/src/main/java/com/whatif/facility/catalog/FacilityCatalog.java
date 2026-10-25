package com.whatif.facility.catalog;

import com.whatif.facility.api.FacilityType;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * B1 내부 시설 목록(P02·P03용). B2는 쓰지 않는다(B2는 FacilityCatalogGateway만 쓴다).
 * 구현: InMemoryFacilityCatalog(기본) | jdbc.JdbcFacilityCatalog(whatif.facility.gateway=jdbc). search는 소규모 목록 전제(CONTRACT 1장, 페이지네이션 없음).
 */
public interface FacilityCatalog {
    List<FacilityRecord> all();

    default Optional<FacilityRecord> find(String facilityId) {
        return all().stream().filter(r -> r.snapshot().facilityId().equals(facilityId)).findFirst();
    }

    /**
     * openapi P02. 모든 조건은 null이면 적용하지 않는다.
     * keyword: 시설명과 aliases의 부분 일치(대소문자 무시). region: 정확히 일치. predictable=true: B1 supported=true만.
     */
    default List<FacilityRecord> search(String keyword, FacilityType facilityType, String region, Boolean predictable) {
        String k = keyword == null ? null : keyword.toLowerCase(Locale.ROOT);
        return all().stream()
                .filter(r -> k == null || contains(r.snapshot().name(), k) || r.aliases().stream().anyMatch(a -> contains(a, k)))
                .filter(r -> facilityType == null || r.snapshot().facilityType() == facilityType)
                .filter(r -> region == null || region.equals(r.snapshot().region()))
                .filter(r -> !Boolean.TRUE.equals(predictable) || r.snapshot().supported())
                .toList();
    }

    private static boolean contains(String text, String lowerKeyword) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(lowerKeyword);
    }
}
