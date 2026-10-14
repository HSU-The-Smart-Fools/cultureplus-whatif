package com.whatif.facility.catalog;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.time.LocalDate;

/**
 * openapi Coverage. 네 필드 모두 null 가능하고 키는 항상 나온다.
 * 과거 관측 자료 범위는 2025-01-01~2025-12-31뿐이다(CONTRACT 7장). 범위 밖 날짜는 만들 수 없다.
 * DB에도 같은 제약이 있다(V202610141344__b1_coverage_2025.sql). 범위가 바뀌면 둘을 함께 바꾼다.
 * MOCK은 실제 coverage가 없으므로 {@link #mockNone()}(examples/03).
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@JsonPropertyOrder({"start_date", "end_date", "aggregation_unit", "reason_code"})
public record Coverage(
        @JsonProperty("start_date") LocalDate startDate,
        @JsonProperty("end_date") LocalDate endDate,
        @JsonProperty("aggregation_unit") String aggregationUnit,
        @JsonProperty("reason_code") String reasonCode) {

    public static final LocalDate OBSERVED_FIRST = LocalDate.of(2025, 1, 1);
    public static final LocalDate OBSERVED_LAST = LocalDate.of(2025, 12, 31);
    public static final String CULTUREPLUS_WEEK = "CULTUREPLUS_WEEK";
    public static final String MOCK_HAS_NO_REAL_COVERAGE = "MOCK_HAS_NO_REAL_COVERAGE";

    public Coverage {
        requireObserved("start_date", startDate);
        requireObserved("end_date", endDate);
        if (startDate != null && endDate != null && startDate.isAfter(endDate))
            throw new IllegalArgumentException("coverage start_date > end_date: " + startDate + " > " + endDate);
        if (aggregationUnit != null && !CULTUREPLUS_WEEK.equals(aggregationUnit))
            throw new IllegalArgumentException("coverage aggregation_unit은 CULTUREPLUS_WEEK 또는 null: " + aggregationUnit);
    }

    public static Coverage mockNone() {
        return new Coverage(null, null, CULTUREPLUS_WEEK, MOCK_HAS_NO_REAL_COVERAGE);
    }

    private static void requireObserved(String field, LocalDate d) {
        if (d != null && (d.isBefore(OBSERVED_FIRST) || d.isAfter(OBSERVED_LAST)))
            throw new IllegalArgumentException("coverage " + field + "는 " + OBSERVED_FIRST + "~" + OBSERVED_LAST + " 안이어야 한다: " + d);
    }
}
