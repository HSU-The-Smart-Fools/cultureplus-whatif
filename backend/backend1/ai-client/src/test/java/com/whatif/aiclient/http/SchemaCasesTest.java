package com.whatif.aiclient.http;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 스키마 사례 묶음(test resources schema-cases/*.json, 각 사례 {name, schema, body, expect[, note]}).
 * expect는 사례를 만든 의도(변형 종류)로 정했다. 판정은 build/schema-verdicts.json에 써서
 * 같은 사례를 Python OAS30Validator(check_contract.py와 같은 설정)로 판정한 결과와 비교한다(PR 본문의 교차 검증 표).
 */
class SchemaCasesTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final OpenApiResponseValidator V = OpenApiResponseValidator.fromClasspath();
    static final List<String> FILES = List.of("AIAttributeCandidates", "AIValidateResponse", "AIJobAccepted", "AIJobStatus",
            "AIJobResult", "Health", "ApiError", "SimulationStatus");

    static List<JsonNode> cases() {
        List<JsonNode> all = new ArrayList<>();
        for (String f : FILES) {
            try (InputStream in = SchemaCasesTest.class.getResourceAsStream("/schema-cases/" + f + ".json")) {
                for (JsonNode c : JSON.readTree(in)) all.add(c);
            } catch (IOException e) {
                throw new IllegalStateException(f, e);
            }
        }
        return all;
    }

    @Test
    @DisplayName("사례 묶음: 모든 사례가 expect대로 판정되고, 판정을 build/schema-verdicts.json에 쓴다")
    void allCasesMatchExpectation() throws IOException {
        List<JsonNode> cases = cases();
        assertTrue(cases.size() >= 100, "cases " + cases.size());
        Map<String, Object> verdicts = new LinkedHashMap<>();
        List<String> wrong = new ArrayList<>();
        for (JsonNode c : cases) {
            List<String> v = V.validate(c.get("schema").stringValue(), c.get("body"));
            String verdict = v.isEmpty() ? "valid" : "invalid";
            verdicts.put(c.get("name").stringValue(), Map.of("verdict", verdict, "violations", v));
            if (!verdict.equals(c.get("expect").stringValue())) wrong.add(c.get("name").stringValue() + " " + v);
        }
        Path out = Path.of(System.getProperty("schema.verdicts"));
        Files.createDirectories(out.getParent());
        JSON.writerWithDefaultPrettyPrinter().writeValue(out.toFile(), verdicts);
        assertEquals(List.of(), wrong);
    }

    @Test
    @DisplayName("examples 13·15·16·17·18·26은 해당 내부 스키마를 통과한다")
    void examplesPass() {
        for (String[] e : new String[][]{{"13_internal_validate_response.json", "AIValidateResponse"},
                {"15_internal_job_accepted.json", "AIJobAccepted"}, {"16_internal_job_status.json", "AIJobStatus"},
                {"17_internal_job_result.json", "AIJobResult"}, {"18_internal_health.json", "Health"},
                {"26_internal_job_result_fallback.json", "AIJobResult"}, {"19_error_result_not_ready.json", "ApiError"}}) {
            JsonNode body = JSON.readTree(Path.of(System.getProperty("contract.examples"), e[0]).toFile());
            assertEquals(List.of(), V.validate(e[1], body), e[0]);
        }
    }

    @Test
    @DisplayName("계약에 지원하지 않는 키워드·format·$ref가 생기면 생성 시 실패한다(조용히 통과시키지 않음)")
    void unsupportedKeywordsFailFast() {
        for (String schema : new String[]{
                "{\"type\":\"object\",\"oneOf\":[]}",
                "{\"type\":\"string\",\"format\":\"uuid\"}",
                "{\"type\":\"object\",\"additionalProperties\":{\"type\":\"string\"}}",
                "{\"$ref\":\"#/components/schemas/Nope\"}",
                "{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"integer\",\"exclusiveMinimum\":true}}}"}) {
            ObjectNode spec = JSON.createObjectNode();
            spec.putObject("components").putObject("schemas").set("X", JSON.readTree(schema));
            assertThrows(IllegalStateException.class, () -> new OpenApiResponseValidator(spec), schema);
        }
    }

    @Test
    @DisplayName("format 함수: jsonschema is_date / rfc3339_validator(대문자로 바꾼 뒤)와 같은 규칙")
    void formatFunctions() {
        assertTrue(OpenApiResponseValidator.isDate("2028-02-29"));
        for (String bad : new String[]{"2026-02-30", "2026-2-03", "0000-01-01", "2026-10-14\n", "２０２６-10-14", "20261014"}) {
            assertFalse(OpenApiResponseValidator.isDate(bad), bad);
        }
        for (String good : new String[]{"2026-10-14T09:00:00Z", "2026-10-14t09:00:00z", "2026-10-14T09:00:00.5+09:00"}) {
            assertTrue(OpenApiResponseValidator.isDateTime(good), good);
        }
        for (String bad : new String[]{"2026-12-31T23:59:60Z", "2026-10-14T09:00:00", "2026-10-14 09:00:00Z",
                "2026-02-30T09:00:00Z", "2026-10-14T24:00:00Z", "2026-10-14T09:00:00+24:00", "2026-10-14T09:00:00Z\n"}) {
            assertFalse(OpenApiResponseValidator.isDateTime(bad), bad);
        }
    }

    @Test
    @DisplayName("위반 문자열에는 경로·키워드만 있고 응답 값은 없다")
    void violationsHaveNoValues() {
        JsonNode body = JSON.readTree("{\"status\":\"SECRET_VALUE\",\"service\":\"cultureplus-ai\",\"data_mode\":\"MOCK\",\"model_version\":\"m\"}");
        List<String> v = V.validate("Health", body);
        assertEquals(List.of("$.status: enum"), v);
        assertTrue(Stream.of(v.toString()).noneMatch(s -> s.contains("SECRET_VALUE")));
    }
}
