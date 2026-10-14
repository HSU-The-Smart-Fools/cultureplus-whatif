package com.whatif.facility.catalog;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 과거 관측 coverage는 2025-01-01~2025-12-31만 (CONTRACT 7장). */
class CoverageTest {
    @Test
    void mockHasNullDatesAndReason() {
        Coverage c = Coverage.mockNone();
        assertNull(c.startDate());
        assertNull(c.endDate());
        assertEquals("CULTUREPLUS_WEEK", c.aggregationUnit());
        assertEquals("MOCK_HAS_NO_REAL_COVERAGE", c.reasonCode());
    }

    @ParameterizedTest(name = "허용 {0}~{1}")
    @CsvSource(nullValues = "NULL", value = {
            "2025-01-01, 2025-12-31", "2025-03-03, 2025-03-09", "NULL, 2025-06-30", "2025-06-01, NULL", "NULL, NULL"})
    void insideObservedRangeAccepted(String s, String e) {
        assertDoesNotThrow(() -> new Coverage(d(s), d(e), Coverage.CULTUREPLUS_WEEK, null));
    }

    @ParameterizedTest(name = "거절 {0}~{1}")
    @CsvSource(nullValues = "NULL", value = {
            "2024-12-31, 2025-12-31", "2025-01-01, 2026-01-01", "2024-01-01, NULL", "NULL, 2026-03-01",
            "2025-12-31, 2025-01-01"})
    void outsideRangeOrReversedRejected(String s, String e) {
        assertThrows(IllegalArgumentException.class, () -> new Coverage(d(s), d(e), Coverage.CULTUREPLUS_WEEK, null));
    }

    @Test
    void unknownAggregationUnitRejected() {
        assertThrows(IllegalArgumentException.class, () -> new Coverage(null, null, "MONTH", null));
        assertDoesNotThrow(() -> new Coverage(null, null, null, "SOME_REASON"));
    }

    private static LocalDate d(String s) { return s == null ? null : LocalDate.parse(s); }
}
