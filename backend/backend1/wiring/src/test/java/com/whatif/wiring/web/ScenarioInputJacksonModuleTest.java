package com.whatif.wiring.web;

import com.whatif.scenario.model.ScenarioInput;
import com.whatif.scenario.stub.BasicScenarioValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.InvalidNullException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 앱과 같은 customizer(JacksonStrictConfig)로 만든 JsonMapper에서 ScenarioInput 역직렬화 규칙을 확인한다. */
class ScenarioInputJacksonModuleTest {
    static final JsonMapper MAPPER;
    static {
        JsonMapper.Builder b = JsonMapper.builder();
        new JacksonStrictConfig().whatifStrictInput().customize(b);
        MAPPER = b.build();
    }
    final BasicScenarioValidator validator = new BasicScenarioValidator();

    static ObjectNode example06() { return (ObjectNode) Examples.read("06_simulation_request.json"); }

    static ScenarioInput read(ObjectNode n) { return MAPPER.readValue(n.toString(), ScenarioInput.class); }

    static String path(JacksonException e) {
        return e.getPath().stream().map(r -> r.getPropertyName()).collect(Collectors.joining("."));
    }

    @Test
    void example06MapsSnakeCaseAndIsValid() {
        ScenarioInput in = read(example06());
        assertEquals("주말 미디어아트 특별전", in.programName());
        assertEquals("PER_PERSON", in.fee().feeBasis());
        assertEquals("[20S, 30S]", in.targetAudience().ageGroups().toString());
        assertNull(in.operatingSchedule().closedDates());   // 생략 → null(검증기가 []로 정규화)
        assertTrue(validator.validate(in).isBusinessValid());
    }

    @ParameterizedTest(name = "생략 통과: {0}")
    @ValueSource(strings = {"fee", "target_audience", "confirmed_attributes", "indoor_outdoor", "fee.fee_basis",
            "target_audience.gender"})
    void omittedOptionalPasses(String path) {
        ObjectNode n = example06();
        int dot = path.indexOf('.');
        if (dot < 0) n.remove(path); else ((ObjectNode) n.get(path.substring(0, dot))).remove(path.substring(dot + 1));
        assertTrue(validator.validate(read(n)).isBusinessValid(), path);
    }

    @Test
    void indoorOutdoorNullAllowed() {
        ObjectNode n = example06();
        n.putNull("indoor_outdoor");
        assertNull(read(n).indoorOutdoor());
    }

    @ParameterizedTest(name = "명시적 null 400: {0}")
    @ValueSource(strings = {"fee", "target_audience", "confirmed_attributes", "plan_id", "plan_version",
            "operating_schedule.closed_dates", "fee.fee_basis"})
    void explicitNullRejectedWithPath(String path) {
        ObjectNode n = example06();
        int dot = path.indexOf('.');
        if (dot < 0) n.putNull(path); else ((ObjectNode) n.get(path.substring(0, dot))).putNull(path.substring(dot + 1));
        JacksonException e = assertThrows(JacksonException.class, () -> read(n));
        assertInstanceOf(InvalidNullException.class, e);
        assertEquals(path, path(e));
    }

    @Test
    void everyConstantPathIsCovered() {   // 상수에 경로가 추가되면 위 테스트 목록도 늘려야 한다
        assertEquals(7, ScenarioInput.NON_NULL_IF_PRESENT.size());
    }

    @ParameterizedTest(name = "모르는 키 400: {0}")
    @CsvSource({"'', data_mode", "operating_schedule, holiday", "fee, discount", "target_audience, region"})
    void unknownKeyRejected(String parent, String key) {
        ObjectNode n = example06();
        (parent.isEmpty() ? n : (ObjectNode) n.get(parent)).put(key, "X");
        UnrecognizedPropertyException e = assertThrows(UnrecognizedPropertyException.class, () -> read(n));
        assertEquals(key, e.getPropertyName());
    }

    @Test
    void camelCaseKeyIsUnknown() {   // snake_case만 받는다
        ObjectNode n = example06();
        n.set("programName", n.remove("program_name"));
        assertThrows(UnrecognizedPropertyException.class, () -> read(n));
    }

    @Test
    void year2026DatesAreNotFormatErrors() {
        ObjectNode n = example06();
        n.put("start_date", "2026-12-05").put("end_date", "2026-12-27");
        assertTrue(validator.validate(read(n)).isBusinessValid());
    }

    // ---- 스칼라 타입 강제 변환 금지 (JacksonStrictConfig, 전역)

    @Test
    void numericFeeAccepted() {
        ObjectNode n = example06();
        ((ObjectNode) n.get("fee")).put("adult_fee_krw", 5000);
        assertEquals(5000L, read(n).fee().adultFeeKrw());
    }

    @ParameterizedTest(name = "강제 변환 거절: {0} = {1}")
    @CsvSource(delimiter = '|', value = {
            "fee.adult_fee_krw   | \"5000\"",
            "fee.adult_fee_krw   | 5000.5",
            "fee.adult_fee_krw   | \"\"",
            "plan_version        | \"1\"",
            "plan_version        | 1.0",
            "program_name        | 123",
            "program_name        | true",
            "fee.fee_type        | 1"})
    void scalarCoercionRejected(String path, String rawJson) {
        ObjectNode n = example06();
        if (path.startsWith("plan_")) n.put("plan_id", "PLAN_X");   // plan_id/plan_version은 같이 보내는 값
        int dot = path.indexOf('.');
        ObjectNode parent = dot < 0 ? n : (ObjectNode) n.get(path.substring(0, dot));
        parent.set(path.substring(dot + 1), MAPPER.readTree(rawJson));
        JacksonException e = assertThrows(JacksonException.class, () -> read(n));
        assertInstanceOf(MismatchedInputException.class, e, e.getMessage());
        assertEquals(path, path(e));
    }

    record Flags(boolean on, int count, String name) { }

    @ParameterizedTest(name = "일반 DTO에도 적용: {0}")
    @ValueSource(strings = {
            "{\"on\":\"true\",\"count\":1,\"name\":\"a\"}",
            "{\"on\":1,\"count\":1,\"name\":\"a\"}",
            "{\"on\":true,\"count\":\"1\",\"name\":\"a\"}",
            "{\"on\":true,\"count\":1.5,\"name\":\"a\"}",
            "{\"on\":true,\"count\":1,\"name\":2}"})
    void coercionRejectedForAnyDto(String json) {
        assertThrows(MismatchedInputException.class, () -> MAPPER.readValue(json, Flags.class));
    }

    @Test
    void exactTypesAcceptedForAnyDto() {
        assertEquals(new Flags(true, 1, "a"), MAPPER.readValue("{\"on\":true,\"count\":1,\"name\":\"a\"}", Flags.class));
    }
}
