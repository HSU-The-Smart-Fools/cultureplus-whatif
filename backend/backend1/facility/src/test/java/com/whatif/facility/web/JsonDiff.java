package com.whatif.facility.web;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.TreeSet;

/** examples와 응답을 필드 경로 단위로 비교한다. 빈 목록이면 같다. */
final class JsonDiff {
    static final JsonMapper JSON = JsonMapper.builder().build();

    static JsonNode example(String file) {
        return JSON.readTree(Path.of(System.getProperty("contract.examples"), file).toFile());
    }

    static List<String> diff(JsonNode expected, JsonNode actual) {
        List<String> out = new ArrayList<>();
        walk("$", expected, actual, out);
        return out;
    }

    private static void walk(String path, JsonNode e, JsonNode a, List<String> out) {
        if (e.isObject() && a.isObject()) {
            TreeSet<String> keys = new TreeSet<>();
            for (Iterator<String> it = e.propertyNames().iterator(); it.hasNext(); ) keys.add(it.next());
            for (Iterator<String> it = a.propertyNames().iterator(); it.hasNext(); ) keys.add(it.next());
            for (String k : keys) {
                if (!e.has(k)) out.add(path + "." + k + ": 응답에만 있음 = " + a.get(k));
                else if (!a.has(k)) out.add(path + "." + k + ": 응답에 없음 (기대 " + e.get(k) + ")");
                else walk(path + "." + k, e.get(k), a.get(k), out);
            }
        } else if (e.isArray() && a.isArray()) {
            if (e.size() != a.size()) out.add(path + ": 배열 길이 " + e.size() + " ≠ " + a.size());
            for (int i = 0; i < Math.min(e.size(), a.size()); i++) walk(path + "[" + i + "]", e.get(i), a.get(i), out);
        } else if (!e.equals(a)) {
            out.add(path + ": 기대 " + e + " ≠ 응답 " + a);
        }
    }

    private JsonDiff() { }
}
