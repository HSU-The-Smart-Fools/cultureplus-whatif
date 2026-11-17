package com.whatif.scenario.model;

import com.whatif.common.hash.Sha256CanonicalHasher;
import com.whatif.scenario.stub.BasicScenarioValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * #21이 NormalizedScenario에 aiOptions를 더했다. aiOptions가 없으면 정규 JSON과 SHA-256이 #21 이전과 같아야
 * 기존 simulation_id 멱등키·fingerprint가 바뀌지 않는다.
 * 아래 두 상수는 #21 머지 직전 main(39a8870^1)의 common·scenario 코드로 examples/06 동등 입력을 정규화해 얻은 값이다.
 */
class NormalizedScenarioHashCompatibilityTest {
    static final String PRE_21_CANONICAL =
            "{\"confirmed_attributes\":[],\"description\":\"주말 오후 실내에서 진행하는 미디어아트 전시\",\"end_date\":\"2026-11-29\","
            + "\"event_type\":\"EXHIBITION\",\"facility_id\":\"FAC_DEMO_001\","
            + "\"fee\":{\"adult_fee_krw\":5000,\"child_fee_krw\":null,\"fee_basis\":\"PER_PERSON\",\"fee_type\":\"PAID\"},"
            + "\"indoor_outdoor\":\"INDOOR\","
            + "\"operating_schedule\":{\"closed_dates\":[],\"days_of_week\":[\"SAT\",\"SUN\"],\"end_time\":\"20:00\",\"start_time\":\"14:00\"},"
            + "\"program_name\":\"주말 미디어아트 특별전\",\"start_date\":\"2026-11-16\","
            + "\"target_audience\":{\"age_groups\":[\"20S\",\"30S\"],\"gender\":null}}";
    static final String PRE_21_SHA256 = "b0de459f57975ddf34b81e655273b5d1a4e6be8307d1e3377743177f2d06d849";

    final Sha256CanonicalHasher hasher = new Sha256CanonicalHasher();

    /** examples/06과 같은 값(공백·요일·연령 순서를 흐트러뜨려 정규화까지 거친다). aiOptions 없음. */
    static NormalizedScenario example06() {
        var in = new ScenarioInput(" 주말 미디어아트 특별전 ", "EXHIBITION", "주말 오후 실내에서 진행하는 미디어아트 전시", "FAC_DEMO_001",
                "2026-11-16", "2026-11-29", new ScenarioInput.Schedule(List.of("SUN", "SAT"), "14:00", "20:00", null),
                new ScenarioInput.FeeInput("PAID", 5000L, null, "PER_PERSON"), "INDOOR",
                new ScenarioInput.TargetAudienceInput(List.of("30S", "20S"), null), null, null, null);
        var normalized = new BasicScenarioValidator().validate(in).normalized();
        assertNull(normalized.aiOptions());
        return normalized;
    }

    static NormalizedScenario withAiOptions(NormalizedScenario s, AiOptions options) {
        return new NormalizedScenario(s.programName(), s.eventType(), s.description(), s.facilityId(), s.startDate(), s.endDate(),
                s.operatingSchedule(), s.fee(), s.indoorOutdoor(), s.targetAudience(), s.confirmedAttributes(), options);
    }

    @Test
    @DisplayName("aiOptions == null: 정규 JSON·SHA-256이 #21 이전 값과 같다 (examples/06)")
    void nullAiOptionsKeepsPre21CanonicalAndHash() {
        var tree = example06().toJsonTree();
        assertFalse(tree.containsKey("ai_options"));
        assertEquals(PRE_21_CANONICAL, hasher.canonicalJson(tree));
        assertEquals(PRE_21_SHA256, hasher.sha256Hex(tree));
    }

    @Test
    @DisplayName("11인자 생성자(#21 이전 호출부)와 aiOptions=null 12인자 생성자는 같은 해시")
    void legacyConstructorEqualsExplicitNull() {
        var s = example06();
        var legacy = new NormalizedScenario(s.programName(), s.eventType(), s.description(), s.facilityId(), s.startDate(), s.endDate(),
                s.operatingSchedule(), s.fee(), s.indoorOutdoor(), s.targetAudience(), s.confirmedAttributes());
        assertEquals(PRE_21_SHA256, hasher.sha256Hex(legacy.toJsonTree()));
        assertEquals(PRE_21_SHA256, hasher.sha256Hex(withAiOptions(s, null).toJsonTree()));
    }

    @Test
    @DisplayName("aiOptions == null: examples/14 simulation_request와 정규 JSON이 같다")
    void nullAiOptionsMatchesExample14() throws Exception {
        assertEquals(hasher.canonicalJson(example("14_internal_job_request.json").get("simulation_request")),
                hasher.canonicalJson(example06().toJsonTree()));
    }

    @Test
    @DisplayName("aiOptions가 있으면 해시가 달라진다(선택 기능 요청은 별도 멱등키)")
    void presentAiOptionsChangesHash() {
        assertNotEquals(PRE_21_SHA256, hasher.sha256Hex(withAiOptions(example06(), new AiOptions(false, null, null)).toJsonTree()));
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> example(String file) throws Exception {
        try (Reader r = Files.newBufferedReader(Path.of(System.getProperty("contract.examples"), file))) {
            return (Map<String, Object>) longs(new Yaml().load(r));
        }
    }

    static Object longs(Object v) {
        if (v instanceof Integer i) return i.longValue();
        if (v instanceof Map<?, ?> m) { Map<String, Object> o = new LinkedHashMap<>(); m.forEach((k, x) -> o.put((String) k, longs(x))); return o; }
        if (v instanceof List<?> l) { List<Object> o = new ArrayList<>(); l.forEach(x -> o.add(longs(x))); return o; }
        return v;
    }
}
