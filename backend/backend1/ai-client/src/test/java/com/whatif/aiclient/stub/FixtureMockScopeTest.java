package com.whatif.aiclient.stub;

import com.whatif.aiclient.dto.AiDtos;
import com.whatif.common.DataMode;
import com.whatif.scenario.model.NormalizedScenario;
import com.whatif.scenario.model.ScenarioInput;
import com.whatif.scenario.stub.BasicScenarioValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/** I02 MOCK 범위: CONTRACT 1장 closed_dates·MOCK 고정 조건 항목. 고정 조건이면 examples/13, 아니면 predictable=false + UNSUPPORTED_MOCK_SCENARIO. */
class FixtureMockScopeTest {
    static final JsonMapper SNAKE = JsonMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
    final FixtureInternalAiClient cli = new FixtureInternalAiClient(Map::of);

    /** examples/06 입력. 바꿀 부분만 op로 덮어쓴다. */
    static ScenarioInput base(UnaryOperator<ScenarioInput> op) {
        return op.apply(new ScenarioInput("주말 미디어아트 특별전", "EXHIBITION", "주말 오후 실내에서 진행하는 미디어아트 전시", "FAC_DEMO_001",
                "2026-11-16", "2026-11-29", new ScenarioInput.Schedule(List.of("SAT", "SUN"), "14:00", "20:00", null),
                new ScenarioInput.FeeInput("PAID", 5000L, null, "PER_PERSON"), "INDOOR",
                new ScenarioInput.TargetAudienceInput(List.of("20S", "30S"), null), null, null, null));
    }

    static ScenarioInput with(ScenarioInput s, String facility, String type, String start, String end, ScenarioInput.Schedule sch) {
        return new ScenarioInput(s.programName(), type, s.description(), facility, start, end, sch, s.fee(), s.indoorOutdoor(),
                s.targetAudience(), s.confirmedAttributes(), s.planId(), s.planVersion());
    }

    static ScenarioInput.Schedule sch(List<String> days, String st, String et, List<String> closed) {
        return new ScenarioInput.Schedule(days, st, et, closed);
    }

    AiDtos.ValidateResponse validate(ScenarioInput in) {
        var o = new BasicScenarioValidator().validate(in);
        assertTrue(o.isBusinessValid(), "fixture input must pass local validation: " + in);
        NormalizedScenario n = o.normalized();
        return cli.validate(new AiDtos.ValidateRequest(n, List.of(), LocalDate.parse("2026-10-14"), DataMode.MOCK), "req-1");
    }

    @Test
    @DisplayName("examples/06 → examples/13과 전체 동일")
    @SuppressWarnings("unchecked")
    void inScopeEqualsExample13() {
        Map<String, Object> expected = SNAKE.readValue(Path.of(System.getProperty("contract.examples"), "13_internal_validate_response.json").toFile(), Map.class);
        Map<String, Object> actual = SNAKE.convertValue(validate(base(s -> s)), Map.class);
        assertEquals(expected, actual);
    }

    static Stream<org.junit.jupiter.params.provider.Arguments> outside() {
        var d = sch(List.of("SAT", "SUN"), "14:00", "20:00", null);
        return Stream.of(
                arguments("M1 facility", (UnaryOperator<ScenarioInput>) s -> with(s, "FAC_OTHER", "EXHIBITION", "2026-11-16", "2026-11-29", d), "facility_id"),
                arguments("M2 event_type", (UnaryOperator<ScenarioInput>) s -> with(s, "FAC_DEMO_001", "PERFORMANCE", "2026-11-16", "2026-11-29", d), "event_type"),
                arguments("M3 start (12월)", (UnaryOperator<ScenarioInput>) s -> with(s, "FAC_DEMO_001", "EXHIBITION", "2026-12-05", "2026-12-13", d), "start_date"),
                arguments("M3 end", (UnaryOperator<ScenarioInput>) s -> with(s, "FAC_DEMO_001", "EXHIBITION", "2026-11-16", "2026-11-22", d), "end_date"),
                arguments("M4 days", (UnaryOperator<ScenarioInput>) s -> with(s, "FAC_DEMO_001", "EXHIBITION", "2026-11-16", "2026-11-29", sch(List.of("SAT"), "14:00", "20:00", null)), "operating_schedule.days_of_week"),
                arguments("M5 start_time", (UnaryOperator<ScenarioInput>) s -> with(s, "FAC_DEMO_001", "EXHIBITION", "2026-11-16", "2026-11-29", sch(List.of("SAT", "SUN"), "13:00", "20:00", null)), "operating_schedule.start_time"),
                arguments("M5 end_time", (UnaryOperator<ScenarioInput>) s -> with(s, "FAC_DEMO_001", "EXHIBITION", "2026-11-16", "2026-11-29", sch(List.of("SAT", "SUN"), "14:00", "19:00", null)), "operating_schedule.end_time"),
                arguments("M6 closed_dates (examples/27 값)", (UnaryOperator<ScenarioInput>) s -> with(s, "FAC_DEMO_001", "EXHIBITION", "2026-11-16", "2026-11-29", sch(List.of("SAT", "SUN"), "14:00", "20:00", List.of("2026-11-22"))), "operating_schedule.closed_dates"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("outside")
    @DisplayName("MOCK 고정 조건 밖 → predictable=false + UNSUPPORTED_MOCK_SCENARIO(field=처음 어긋난 필드)")
    void outsideScope(String label, UnaryOperator<ScenarioInput> op, String field) {
        AiDtos.ValidateResponse r = validate(base(op));
        assertTrue(r.facilitySupported());
        assertFalse(r.predictable());
        assertNull(r.dataSnapshotId());
        assertNull(r.modelVersion());
        assertEquals(List.of(), r.fallbackModelVersions());
        assertEquals(List.of(), r.inputs());
        assertEquals(List.of(), r.warnings());
        assertEquals(1, r.issues().size());
        assertEquals("UNSUPPORTED_MOCK_SCENARIO", r.issues().get(0).code());
        assertEquals(field, r.issues().get(0).field());
    }

    @Test
    @DisplayName("운영 요일이 아닌 휴무일은 정규화에서 빠져 범위 안(CONTRACT 1장 closed_dates 항목)")
    void nonOperatingClosedDateStaysInScope() {
        AiDtos.ValidateResponse r = validate(base(s -> with(s, "FAC_DEMO_001", "EXHIBITION", "2026-11-16", "2026-11-29",
                sch(List.of("SAT", "SUN"), "14:00", "20:00", List.of("2026-11-18")))));
        assertTrue(r.predictable());
    }

    @Test
    @DisplayName("STORED 필드만 바꾸면 같은 고정 응답(CONTRACT 1장 MOCK 고정 조건 항목)")
    void storedFieldsOnly() {
        AiDtos.ValidateResponse ref = validate(base(s -> s));
        AiDtos.ValidateResponse r = validate(base(s -> new ScenarioInput("다른 이름", s.eventType(), "다른 설명", s.facilityId(), s.startDate(),
                s.endDate(), s.operatingSchedule(), new ScenarioInput.FeeInput("FREE", null, null, null), "OUTDOOR",
                new ScenarioInput.TargetAudienceInput(List.of("60S"), "F"), null, null, null)));
        assertEquals(ref, r);
    }

    @Test
    @DisplayName("confirmed_attributes가 있으면 inputs는 STORED/NOT_MODEL_VALIDATED(계약에 명시 없음)")
    void confirmedAttributesStored() {
        NormalizedScenario n = new BasicScenarioValidator().validate(base(s -> s)).normalized();
        NormalizedScenario withAttr = new NormalizedScenario(n.programName(), n.eventType(), n.description(), n.facilityId(), n.startDate(),
                n.endDate(), n.operatingSchedule(), n.fee(), n.indoorOutdoor(), n.targetAudience(), List.of("ATTR_001"));
        var r = cli.validate(new AiDtos.ValidateRequest(withAttr, List.of(), LocalDate.parse("2026-10-14"), DataMode.MOCK), "req-1");
        assertTrue(r.predictable());
        assertEquals(new AiDtos.InputApplication("confirmed_attributes", "STORED", "NOT_MODEL_VALIDATED"), r.inputs().get(10));
    }
}
