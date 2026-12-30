package com.whatif.aiclient.http;

import com.whatif.aiclient.model.OfficialFacilityMapping;
import com.whatif.aiclient.model.PythonAiExtensions;
import com.whatif.scenario.model.AiOptions;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.*;

/** 채택안(2026-11-27) result.adopted 전달: 값 검사 후 그대로, 모르는 버전·URL 문자열·잘못된 키는 보류. */
class PythonAdoptedExtensionTest {
    static final JsonMapper JSON = JsonMapper.builder().build();

    static ObjectNode raw(String adopted) {
        var r = JSON.createObjectNode(); r.set("adopted", JSON.readTree(adopted)); return r;
    }

    @Test void passesCheckedAdoptedBlock() {
        var ext = PythonAiExtensions.extract(raw("""
            {"version":"adopted-2026-11-27","facility":{"code":"SAC","venue":"콘서트홀","n_train":252},
             "forecast":{"visitors":1230,"range_80":[680,1920],"goal":{"goal_visitors":2000,"probability_pct":10}},
             "audience_fit":{"status":"OK","target_fit":{"level":"보통"}},"notices":[]}"""), new AiOptions(false, null, null));
        assertEquals("PROVIDED_ALLOWLISTED_FIELDS_ONLY", ext.at("/availability/adopted").asString());
        assertEquals(1230, ext.at("/blocks/adopted/forecast/visitors").asInt());
        assertEquals("콘서트홀", ext.at("/blocks/adopted/facility/venue").asString());
        PythonAiExtensions.validateStored(ext);
    }

    @Test void withholdsUnknownVersionOrUnsafeText() {
        for (String bad : new String[]{"{\"version\":\"adopted-2026-11-26\"}",
                "{\"version\":\"adopted-2026-11-27\",\"note\":\"https://example.com\"}",
                "{\"version\":\"adopted-2026-11-27\",\"bad<key>\":1}"}) {
            var ext = PythonAiExtensions.extract(raw(bad), new AiOptions(false, null, null));
            assertFalse(ext.get("blocks").has("adopted"), bad);
            assertEquals("WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE", ext.at("/availability/adopted").asString());
        }
    }

    @Test void adoptedFacilitiesAndVenues() {
        assertEquals("SAC_예술의전당", OfficialFacilityMapping.KEYS.get("FAC_SAC"));
        assertEquals("SEJONG_세종문화회관", OfficialFacilityMapping.KEYS.get("FAC_SEJONG"));
        assertTrue(OfficialFacilityMapping.VENUES.get("FAC_SAC").contains("콘서트홀"));
        assertTrue(OfficialFacilityMapping.VENUE_REQUIRED.contains("FAC_SEJONG"));
        assertFalse(OfficialFacilityMapping.VENUE_REQUIRED.contains("FAC_NMK"));
    }
}
