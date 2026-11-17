package com.whatif.aiclient.http;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 계약 openapi_v1.3.json의 components/schemas로 AI 응답 JSON 트리를 검사한다(OpenAPI 3.0 Schema Object).
 * 계약 패키지 tests/check_contract.py(OAS30Validator + format_checker)와 같은 판정을 목표로, 계약에 실제로 쓰인 것만 구현한다:
 * type, nullable, properties, required, additionalProperties(true/false), items, enum, minLength, maxLength, pattern,
 * minimum, maximum, minItems, maxItems, uniqueItems, format(date, date-time), $ref.
 * 그 밖의 키워드·format이 계약에 생기면 조용히 무시하지 않고 생성 시 실패한다(검증기를 먼저 고친다).
 * 위반 문자열에는 JSON 경로와 키워드만 넣는다(응답 값은 넣지 않는다).
 */
public final class OpenApiResponseValidator {
    public static final String CLASSPATH_SPEC = "contract/openapi_v1.3.json";

    private static final Set<String> KEYWORDS = Set.of("type", "nullable", "properties", "required", "additionalProperties",
            "items", "enum", "minLength", "maxLength", "pattern", "minimum", "maximum", "minItems", "maxItems", "uniqueItems",
            "format", "$ref", "description", "example");
    private static final Set<String> FORMATS = Set.of("date", "date-time");
    private static final String REF_PREFIX = "#/components/schemas/";
    /** jsonschema is_date: ASCII ^\d{4}-\d{2}-\d{2}$ + date.fromisoformat */
    private static final Pattern DATE = Pattern.compile("([0-9]{4})-([0-9]{2})-([0-9]{2})");
    /** rfc3339_validator(대문자로 바꾼 뒤 검사, 윤초 없음) */
    private static final Pattern DATE_TIME = Pattern.compile(
            "([0-9]{4})-(0[1-9]|1[0-2])-([0-9]{2})T(?:[01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](?:\\.[0-9]+)?"
                    + "(?:Z|[+-](?:[01][0-9]|2[0-3]):[0-5][0-9])");

    private final JsonNode schemas;
    private final Map<String, Pattern> patterns = new HashMap<>();

    public OpenApiResponseValidator(JsonNode openapi) {
        this.schemas = openapi.path("components").path("schemas");
        if (!schemas.isObject() || schemas.isEmpty()) throw new IllegalArgumentException("components/schemas 없음");
        for (String name : schemas.propertyNames()) checkSupported(schemas.get(name), name);
    }

    /** jar의 contract/openapi_v1.3.json (ai-client build.gradle processResources가 docs/contract에서 넣는다). */
    public static OpenApiResponseValidator fromClasspath() {
        return fromClasspath(CLASSPATH_SPEC);
    }

    public static OpenApiResponseValidator bai11() {
        return fromClasspath("contract/ai-bai-1.1.json");
    }

    private static OpenApiResponseValidator fromClasspath(String resource) {
        try (InputStream in = OpenApiResponseValidator.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException(resource + " 없음");
            return new OpenApiResponseValidator(JsonMapper.builder().build().readTree(in));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(resource + " 읽기 실패", e);
        }
    }

    /** 위반 목록(비어 있으면 통과). schemaName은 components/schemas의 이름(예: AIJobStatus). */
    public List<String> validate(String schemaName, JsonNode instance) {
        JsonNode schema = schemas.get(schemaName);
        if (schema == null) throw new IllegalArgumentException("모르는 스키마: " + schemaName);
        List<String> out = new ArrayList<>();
        check(schema, instance, "$", out);
        return out;
    }

    private void check(JsonNode schema, JsonNode v, String path, List<String> out) {
        if (schema.has("$ref")) {
            check(resolve(schema.get("$ref").stringValue()), v, path, out);
            return;
        }
        if (v.isNull()) {
            // OAS 3.0: type이 있고 nullable이 아니면 null 거절. enum은 null도 따로 검사한다(계약은 nullable enum에 null을 넣어 둔다).
            if (schema.has("type") && !schema.path("nullable").asBoolean(false)) out.add(path + ": null not allowed");
            checkEnum(schema, v, path, out);
            return;
        }
        if (schema.has("type") && !typeMatches(schema.get("type").stringValue(), v)) {
            out.add(path + ": type " + schema.get("type").stringValue());
            return;
        }
        checkEnum(schema, v, path, out);
        if (v.isString()) checkString(schema, v.stringValue(), path, out);
        if (v.isNumber()) checkNumber(schema, v.decimalValue(), path, out);
        if (v.isArray()) checkArray(schema, v, path, out);
        if (v.isObject()) checkObject(schema, v, path, out);
    }

    private static boolean typeMatches(String type, JsonNode v) {
        return switch (type) {
            case "object" -> v.isObject();
            case "array" -> v.isArray();
            case "string" -> v.isString();
            case "boolean" -> v.isBoolean();
            case "integer" -> v.isIntegralNumber();   // 1.0은 거절(OAS30Validator와 같음)
            case "number" -> v.isNumber();
            default -> throw new IllegalStateException("모르는 type: " + type);
        };
    }

    private static void checkEnum(JsonNode schema, JsonNode v, String path, List<String> out) {
        JsonNode e = schema.get("enum");
        if (e == null) return;
        for (JsonNode allowed : e) if (jsonEquals(allowed, v)) return;
        out.add(path + ": enum");
    }

    private void checkString(JsonNode schema, String s, String path, List<String> out) {
        int len = s.codePointCount(0, s.length());   // 코드 포인트 수(Python len과 같음)
        if (schema.has("minLength") && len < schema.get("minLength").intValue()) out.add(path + ": minLength");
        if (schema.has("maxLength") && len > schema.get("maxLength").intValue()) out.add(path + ": maxLength");
        if (schema.has("pattern")) {
            String p = schema.get("pattern").stringValue();
            if (!patterns.computeIfAbsent(p, Pattern::compile).matcher(s).find()) out.add(path + ": pattern");
        }
        if (schema.has("format")) {
            boolean ok = switch (schema.get("format").stringValue()) {
                case "date" -> isDate(s);
                case "date-time" -> isDateTime(s);
                default -> true;
            };
            if (!ok) out.add(path + ": format " + schema.get("format").stringValue());
        }
    }

    private static void checkNumber(JsonNode schema, BigDecimal n, String path, List<String> out) {
        if (schema.has("minimum") && n.compareTo(schema.get("minimum").decimalValue()) < 0) out.add(path + ": minimum");
        if (schema.has("maximum") && n.compareTo(schema.get("maximum").decimalValue()) > 0) out.add(path + ": maximum");
    }

    private void checkArray(JsonNode schema, JsonNode v, String path, List<String> out) {
        if (schema.has("minItems") && v.size() < schema.get("minItems").intValue()) out.add(path + ": minItems");
        if (schema.has("maxItems") && v.size() > schema.get("maxItems").intValue()) out.add(path + ": maxItems");
        if (schema.path("uniqueItems").asBoolean(false)) {
            outer:
            for (int i = 0; i < v.size(); i++) {
                for (int j = i + 1; j < v.size(); j++) {
                    if (jsonEquals(v.get(i), v.get(j))) { out.add(path + ": uniqueItems"); break outer; }
                }
            }
        }
        JsonNode items = schema.get("items");
        if (items != null) for (int i = 0; i < v.size(); i++) check(items, v.get(i), path + "[" + i + "]", out);
    }

    private void checkObject(JsonNode schema, JsonNode v, String path, List<String> out) {
        JsonNode props = schema.path("properties");
        for (JsonNode r : schema.path("required")) {
            if (!v.has(r.stringValue())) out.add(path + "." + r.stringValue() + ": required");
        }
        boolean closed = schema.has("additionalProperties") && !schema.get("additionalProperties").asBoolean();
        for (Map.Entry<String, JsonNode> f : v.properties()) {
            JsonNode ps = props.get(f.getKey());
            String child = path + "." + f.getKey();
            if (ps != null) check(ps, f.getValue(), child, out);
            else if (closed) out.add(child + ": additionalProperties");
        }
    }

    private JsonNode resolve(String ref) {
        if (!ref.startsWith(REF_PREFIX)) throw new IllegalStateException("지원하지 않는 $ref: " + ref);
        JsonNode s = schemas.get(ref.substring(REF_PREFIX.length()));
        if (s == null) throw new IllegalStateException("없는 $ref: " + ref);
        return s;
    }

    /** JSON 값 비교. 숫자는 값으로(1 == 1.0, jsonschema equal과 같음), 불리언과 숫자는 다르다. */
    private static boolean jsonEquals(JsonNode a, JsonNode b) {
        if (a.isNumber() && b.isNumber()) return a.decimalValue().compareTo(b.decimalValue()) == 0;
        if (a.isArray() && b.isArray()) {
            if (a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) if (!jsonEquals(a.get(i), b.get(i))) return false;
            return true;
        }
        if (a.isObject() && b.isObject()) {
            if (a.size() != b.size()) return false;
            for (Map.Entry<String, JsonNode> f : a.properties()) {
                JsonNode o = b.get(f.getKey());
                if (o == null || !jsonEquals(f.getValue(), o)) return false;
            }
            return true;
        }
        return a.equals(b);
    }

    static boolean isDate(String s) {
        Matcher m = DATE.matcher(s);
        return m.matches() && validDay(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
    }

    static boolean isDateTime(String s) {
        Matcher m = DATE_TIME.matcher(s.toUpperCase(Locale.ROOT));
        return m.matches() && validDay(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
    }

    private static boolean validDay(int y, int mo, int d) {
        if (y == 0) return false;
        try {
            LocalDate.of(y, mo, d);
            return true;
        } catch (DateTimeException e) {
            return false;
        }
    }

    private void checkSupported(JsonNode schema, String where) {
        if (!schema.isObject()) throw new IllegalStateException(where + ": 스키마가 객체가 아님");
        Iterator<String> it = schema.propertyNames().iterator();
        while (it.hasNext()) {
            String k = it.next();
            if (!KEYWORDS.contains(k)) throw new IllegalStateException(where + ": 지원하지 않는 키워드 " + k);
        }
        if (schema.has("format") && !FORMATS.contains(schema.get("format").stringValue())) {
            throw new IllegalStateException(where + ": 지원하지 않는 format " + schema.get("format").stringValue());
        }
        if (schema.has("additionalProperties") && !schema.get("additionalProperties").isBoolean()) {
            throw new IllegalStateException(where + ": additionalProperties는 true/false만 지원");
        }
        if (schema.has("pattern")) patterns.computeIfAbsent(schema.get("pattern").stringValue(), Pattern::compile);
        if (schema.has("$ref")) resolve(schema.get("$ref").stringValue());
        for (Map.Entry<String, JsonNode> p : schema.path("properties").properties()) {
            checkSupported(p.getValue(), where + "." + p.getKey());
        }
        if (schema.has("items")) checkSupported(schema.get("items"), where + "[]");
    }
}
