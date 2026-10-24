package com.whatif.aiclient.stub;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * AI 결과 JSON 트리(Map/List) 안전 접근. 값이 없거나 타입이 틀리면 예외 대신 "경로: 사유"를 violations에 넣고 null을 돌려준다.
 * 부모가 null이면(이미 보고됨) 아무것도 넣지 않고 null. 호출자는 null이면 그 값에 기대는 규칙을 건너뛴다.
 * nullable 접근자(…OrNull)는 명시적 null을 허용하므로, null이 "정상 null"인지 "오류"인지는 violations로만 구분된다.
 */
final class Tree {
    private final List<String> v;

    Tree(List<String> violations) { this.v = violations; }

    void add(String path, String reason) { v.add(path + ": " + reason); }

    Map<String, Object> obj(Map<String, Object> m, String key, String path) { return asObj(get(m, key, path, false), path); }
    Map<String, Object> objOrNull(Map<String, Object> m, String key, String path) { return asObj(get(m, key, path, true), path); }
    List<Object> arr(Map<String, Object> m, String key, String path) { return asArr(get(m, key, path, false), path); }
    String str(Map<String, Object> m, String key, String path) { return asStr(get(m, key, path, false), path); }
    String strOrNull(Map<String, Object> m, String key, String path) { return asStr(get(m, key, path, true), path); }
    BigDecimal num(Map<String, Object> m, String key, String path) { return asNum(get(m, key, path, false), path); }
    BigDecimal numOrNull(Map<String, Object> m, String key, String path) { return asNum(get(m, key, path, true), path); }

    Boolean bool(Map<String, Object> m, String key, String path) {
        Object x = get(m, key, path, false);
        if (x == null || x instanceof Boolean) return (Boolean) x;
        add(path, "불리언이 아님"); return null;
    }

    LocalDate date(Map<String, Object> m, String key, String path) { return asDate(str(m, key, path), path); }

    /** 타입을 따지지 않는 값(키는 있어야 하고 null 허용). 동등 비교용. */
    Object raw(Map<String, Object> m, String key, String path) { return get(m, key, path, true); }

    /** 원소가 모두 객체인 배열. 객체가 아닌 원소는 "path[i]: 객체가 아님"으로 보고하고 결과에서 뺀다(인덱스는 원래 위치). */
    List<Indexed> objs(Map<String, Object> m, String key, String path) {
        List<Object> a = arr(m, key, path);
        if (a == null) return null;
        List<Indexed> out = new ArrayList<>();
        for (int i = 0; i < a.size(); i++) {
            Map<String, Object> o = asObj(a.get(i), path + "[" + i + "]");
            if (o == null && a.get(i) == null) add(path + "[" + i + "]", "null 불가");
            if (o != null) out.add(new Indexed(i, path + "[" + i + "]", o));
        }
        return out;
    }

    /** 원소가 모두 문자열인 배열. 하나라도 아니면 보고하고 null. */
    List<String> strs(Map<String, Object> m, String key, String path) {
        List<Object> a = arr(m, key, path);
        if (a == null) return null;
        List<String> out = new ArrayList<>();
        boolean ok = true;
        for (int i = 0; i < a.size(); i++) {
            String s = asStr(a.get(i), path + "[" + i + "]");
            if (s == null) { if (a.get(i) == null) add(path + "[" + i + "]", "null 불가"); ok = false; } else out.add(s);
        }
        return ok ? out : null;
    }

    LocalDate asDate(String s, String path) {
        if (s == null) return null;
        try { return LocalDate.parse(s); } catch (DateTimeParseException e) { add(path, "날짜 형식이 아님 (" + s + ")"); return null; }
    }

    record Indexed(int index, String path, Map<String, Object> node) { }

    private Object get(Map<String, Object> m, String key, String path, boolean nullable) {
        if (m == null) return null;
        if (!m.containsKey(key)) { add(path, "누락"); return null; }
        Object x = m.get(key);
        if (x == null && !nullable) add(path, "null 불가");
        return x;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asObj(Object x, String path) {
        if (x == null) return null;
        if (x instanceof Map<?, ?> mm) {
            for (Object k : mm.keySet()) if (!(k instanceof String)) { add(path, "객체 키가 문자열이 아님"); return null; }
            return (Map<String, Object>) mm;
        }
        add(path, "객체가 아님"); return null;
    }

    @SuppressWarnings("unchecked")
    private List<Object> asArr(Object x, String path) {
        if (x == null) return null;
        if (x instanceof List<?> l) return (List<Object>) l;
        add(path, "배열이 아님"); return null;
    }

    private String asStr(Object x, String path) {
        if (x == null) return null;
        if (x instanceof String s) return s;
        add(path, "문자열이 아님"); return null;
    }

    private BigDecimal asNum(Object x, String path) {
        if (x == null) return null;
        if (x instanceof Number n) {
            try { return new BigDecimal(n.toString()); } catch (NumberFormatException e) { add(path, "유한한 숫자가 아님 (" + n + ")"); return null; }
        }
        add(path, "숫자가 아님"); return null;
    }
}
