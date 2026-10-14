package com.whatif.scenario.stub;

import com.whatif.scenario.api.ValidationOutcome;
import com.whatif.scenario.model.ScenarioInput;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 검증기 단위: 배열 원소 null은 형식 오류(400), 기획 프로그램 날짜에는 2025 제한이 없다. */
class BasicScenarioValidatorInputTest {
    final BasicScenarioValidator v = new BasicScenarioValidator();

    static ScenarioInput input(String start, String end, List<String> days, List<String> closed, List<String> ages, List<String> attrs) {
        return new ScenarioInput("주말 미디어아트 특별전", "EXHIBITION", "주말 오후 실내에서 진행하는 미디어아트 전시", "FAC_DEMO_001",
                start, end, new ScenarioInput.Schedule(days, "14:00", "20:00", closed),
                new ScenarioInput.FeeInput("PAID", 5000L, null, "PER_PERSON"), "INDOOR",
                new ScenarioInput.TargetAudienceInput(ages, null), attrs, null, null);
    }

    static final List<String> WEEKEND = List.of("SAT", "SUN");

    @ParameterizedTest(name = "배열 원소 null → 형식 오류: {0}")
    @CsvSource({"days_of_week", "closed_dates", "age_groups", "confirmed_attributes"})
    void nullArrayElementIsFormatError(String which) {
        List<String> withNull = Arrays.asList("SAT", null);
        ValidationOutcome o = v.validate(input("2026-11-16", "2026-11-29",
                which.equals("days_of_week") ? withNull : WEEKEND,
                which.equals("closed_dates") ? Arrays.asList("2026-11-21", null) : null,
                which.equals("age_groups") ? Arrays.asList("20S", null) : List.of("20S"),
                which.equals("confirmed_attributes") ? Arrays.asList("ATTR_1", null) : List.of()));
        assertTrue(o.hasFormatErrors(), which);
    }

    @ParameterizedTest(name = "2025 제한 없음: {0}~{1}")
    @CsvSource({"2024-06-01, 2024-06-30", "2025-06-01, 2025-06-30", "2026-11-16, 2026-11-29", "2027-03-01, 2027-03-31"})
    void plannedProgramDatesAreNotLimitedTo2025(String start, String end) {
        ValidationOutcome o = v.validate(input(start, end, WEEKEND, null, List.of("20S"), List.of()));
        assertFalse(o.hasFormatErrors(), o.formatErrors().toString());
        assertTrue(o.isBusinessValid(), o.businessIssues().toString());
    }
}
