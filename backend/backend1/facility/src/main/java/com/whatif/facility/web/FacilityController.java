package com.whatif.facility.web;

import com.whatif.common.DataMode;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.error.ApiException;
import com.whatif.facility.api.FacilityType;
import com.whatif.facility.catalog.FacilityCatalog;
import com.whatif.facility.catalog.PlannerOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * P01 options, P02 facilities, P03 facility detail (openapi v1.3).
 * 오류는 ApiException을 던지고 wiring의 ApiExceptionHandler가 ApiError로 바꾼다.
 * 주의: 루트 빌드에 -parameters가 없으므로 @PathVariable/@RequestParam 이름을 반드시 적는다.
 */
@RestController
public class FacilityController {
    private final FacilityCatalog catalog;
    private final DataMode dataMode;

    public FacilityController(FacilityCatalog catalog, @Value("${whatif.data-mode:MOCK}") DataMode dataMode) {
        this.catalog = catalog;
        this.dataMode = dataMode;
    }

    @GetMapping("/api/v1/planner/options")
    public PlannerOptions options() {
        return PlannerOptions.V1_2;
    }

    @GetMapping("/api/v1/facilities")
    public FacilityResponses.Facilities facilities(
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "facility_type", required = false) String facilityType,
            @RequestParam(name = "region", required = false) String region,
            @RequestParam(name = "predictable", required = false) Boolean predictable) {
        if (keyword != null && keyword.length() > 100) throw invalid("keyword");
        FacilityType type = null;
        if (facilityType != null) {
            try { type = FacilityType.valueOf(facilityType); } catch (IllegalArgumentException e) { throw invalid("facility_type"); }
        }
        return new FacilityResponses.Facilities(
                catalog.search(keyword, type, region, predictable).stream()
                        .map(r -> FacilityResponses.Facility.of(r.snapshot())).toList(),
                dataMode);
    }

    @GetMapping("/api/v1/facilities/{facility_id}")
    public FacilityResponses.Detail facility(@PathVariable("facility_id") String facilityId) {
        if (facilityId.isEmpty() || facilityId.length() > 100) throw invalid("facility_id");
        return catalog.find(facilityId)
                .map(r -> FacilityResponses.Detail.of(r, dataMode))
                .orElseThrow(() -> new ApiException(ApiErrorCode.FACILITY_NOT_FOUND, ApiErrorCode.FACILITY_NOT_FOUND.name(),
                        "facility_id", Map.of()));
    }

    private static ApiException invalid(String field) {
        return new ApiException(ApiErrorCode.VALIDATION_ERROR, ApiErrorCode.VALIDATION_ERROR.name(), field, Map.of());
    }
}
