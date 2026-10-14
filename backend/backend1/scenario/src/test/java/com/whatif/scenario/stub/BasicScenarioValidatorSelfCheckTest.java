package com.whatif.scenario.stub;

import com.whatif.common.Issue;
import com.whatif.scenario.api.ValidationOutcome;
import com.whatif.scenario.model.ScenarioInput;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 셀프체크 SC-05~13 이관. examples JSON은 snakeyaml로 읽는다(scenario는 Jackson을 쓰지 않는다). */
class BasicScenarioValidatorSelfCheckTest {
    final BasicScenarioValidator val = new BasicScenarioValidator();
    static final ScenarioInput.Schedule SCH = new ScenarioInput.Schedule(List.of("SUN", "SAT"), "14:00", "20:00", null);

    /** examples/06과 같은 값. 앞뒤 공백·요일·연령 순서를 일부러 흐트러뜨려 정규화를 본다. */
    static ScenarioInput example06Equivalent() {
        return new ScenarioInput(" 주말 미디어아트 특별전 ", "EXHIBITION", "주말 오후 실내에서 진행하는 미디어아트 전시", "FAC_DEMO_001",
                "2026-11-16", "2026-11-29", SCH, new ScenarioInput.FeeInput("PAID", 5000L, null, "PER_PERSON"), "INDOOR",
                new ScenarioInput.TargetAudienceInput(List.of("30S", "20S"), null), null, null, null);
    }

    static ValidationOutcome closedDates27(BasicScenarioValidator v) {   // examples/27의 휴무일 조합
        return v.validate(new ScenarioInput("휴무일 지정 예시", "EXHIBITION", "x", "FAC_DEMO_001", "2026-11-16", "2026-11-29",
                new ScenarioInput.Schedule(List.of("SAT", "SUN"), "14:00", "20:00", List.of("2026-11-22", "2026-11-18", "2026-12-01")),
                null, null, null, null, null, null));
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> example(String file) throws Exception {
        try (Reader r = Files.newBufferedReader(Path.of(System.getProperty("contract.examples"), file))) {
            return (Map<String, Object>) longs(new Yaml().load(r));
        }
    }

    /** snakeyaml은 작은 정수를 Integer로 읽는다. toJsonTree는 금액을 Long으로 두므로 맞춰서 비교한다. */
    static Object longs(Object v) {
        if (v instanceof Integer i) return i.longValue();
        if (v instanceof Map<?, ?> m) { Map<String, Object> o = new LinkedHashMap<>(); m.forEach((k, x) -> o.put((String) k, longs(x))); return o; }
        if (v instanceof List<?> l) { List<Object> o = new ArrayList<>(); l.forEach(x -> o.add(longs(x))); return o; }
        return v;
    }

    static List<String> codes(List<Issue> issues) { return issues.stream().map(Issue::code).toList(); }

    @Test
    @DisplayName("[SC-05] examples/06-equivalent input is valid")
    void example06Valid() {
        assertTrue(val.validate(example06Equivalent()).isBusinessValid());
    }

    @Test
    @DisplayName("[SC-06] normalized scenario == examples/14 simulation_request (trim, day/age sort, closed_dates=[])")
    void normalizedEqualsExample14() throws Exception {
        Object expected = example("14_internal_job_request.json").get("simulation_request");
        assertEquals(expected, longs(val.validate(example06Equivalent()).normalized().toJsonTree()));
    }

    @Test
    @DisplayName("[SC-07] operating days")
    void operatingDays() {
        assertEquals(List.of(LocalDate.parse("2026-11-21"), LocalDate.parse("2026-11-22"), LocalDate.parse("2026-11-28"),
                LocalDate.parse("2026-11-29")), val.validate(example06Equivalent()).operatingDays());
    }

    @Test
    @DisplayName("[SC-08] closed date outside period → business issue")
    void closedDateOutOfPeriod() {
        assertTrue(codes(closedDates27(val).businessIssues()).contains("CLOSED_DATE_OUT_OF_PERIOD"));
    }

    @Test
    @DisplayName("[SC-09] closed date on non-operating weekday → warning")
    void closedDateNotOperatingDay() {
        assertTrue(codes(closedDates27(val).warnings()).contains("CLOSED_DATE_NOT_OPERATING_DAY"));
    }

    @Test
    @DisplayName("[SC-10] normalized closed_dates keeps only effective date")
    void closedDatesNormalized() {
        assertEquals(List.of(LocalDate.parse("2026-11-22")), closedDates27(val).normalized().operatingSchedule().closedDates());
    }

    @Test
    @DisplayName("[SC-11] closed date excluded from operating days")
    void closedDateExcluded() {
        assertFalse(closedDates27(val).operatingDays().contains(LocalDate.parse("2026-11-22")));
    }

    @Test
    @DisplayName("[SC-12] format errors → 400 (4개 이상)")
    void formatErrors() {
        ValidationOutcome bad = val.validate(new ScenarioInput("x", "WRONG", "x", "F", "2026-11-31", "2026-11-29",
                new ScenarioInput.Schedule(List.of("SAT", "SAT"), "25:00", "20:00", null), null, null, null, null, "P", null));
        assertTrue(bad.hasFormatErrors() && bad.formatErrors().size() >= 4, bad.formatErrors().toString());
    }

    @Test
    @DisplayName("[SC-13] date reversed + FREE with amount → business issues")
    void businessIssues() {
        ValidationOutcome rev = val.validate(new ScenarioInput("x", "EXHIBITION", "x", "F", "2026-11-29", "2026-11-16", SCH,
                new ScenarioInput.FeeInput("FREE", 1000L, null, null), null, null, null, null, null));
        assertTrue(codes(rev.businessIssues()).containsAll(List.of("INVALID_DATE_RANGE", "FREE_WITH_AMOUNT")), rev.businessIssues().toString());
    }
}
