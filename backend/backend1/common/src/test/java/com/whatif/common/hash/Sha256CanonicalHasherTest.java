package com.whatif.common.hash;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 셀프체크 SC-01·02 이관. 기대값(expected/06_*)은 Python
 * json.dumps(sort_keys=True, separators=(',',':'), ensure_ascii=False)로 docs/contract/examples/06에서 만든 것이다.
 */
class Sha256CanonicalHasherTest {
    final Sha256CanonicalHasher hasher = new Sha256CanonicalHasher();

    @SuppressWarnings("unchecked")
    static Map<String, Object> example06() {
        return JsonMapper.builder().build().readValue(
                Path.of(System.getProperty("contract.examples"), "06_simulation_request.json").toFile(), Map.class);
    }

    static String resource(String name) throws Exception {
        try (InputStream in = Sha256CanonicalHasherTest.class.getResourceAsStream("/expected/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    @DisplayName("[SC-01] canonical JSON == Python json.dumps(sort_keys, separators) for examples/06")
    void canonicalJsonEqualsPython() throws Exception {
        assertEquals(resource("06_canonical.json"), hasher.canonicalJson(example06()));
    }

    @Test
    @DisplayName("[SC-02] SHA-256 == Python for examples/06")
    void sha256EqualsPython() throws Exception {
        assertEquals(resource("06_sha256.txt"), hasher.sha256Hex(example06()));
    }
}
