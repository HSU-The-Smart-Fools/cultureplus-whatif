package com.whatif.aiclient.model;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reviewed subset of FINAL Python v3.2 {@code decision_card} (ai/prototype/src/whatif/decision/integrate.py build_card).
 *
 * <p>Python writes every cell as a free-text sentence that mixes simulator numbers, LG U+ aggregates, virtual-interview
 * answers and fixed accuracy claims. This projection never writes text and never computes a number. It keeps only rows
 * whose Python {@code answer} sentence matches a known template AND whose every number equals a value that is already
 * public in an allowlisted block of the same result. Everything else is dropped:
 * <ul>
 *   <li>{@code simulator}/{@code lg}/{@code interview}/{@code consistency}/{@code principles}/{@code source_label} cells</li>
 *   <li>fixed accuracy claims in {@code reliability} (e.g. ECE, rank correlation) — only the best-window rank label is kept,
 *       because it is the same label already public in {@code best_windows}</li>
 *   <li>rows whose meaning depends on unpublished data (LG suggestion text, weekend origins, under-reached districts,
 *       interview answers) — the whole row is withheld, never shortened</li>
 *   <li>a best-window suggestion that starts before the forecast date (Python searches the whole calendar year)</li>
 *   <li>Tier B (reference estimate) cards</li>
 * </ul>
 * Each kept row carries {@code basis}: {@code SIMULATOR} (model numbers) or {@code LG_REFERENCE} (built on LG U+ aggregates;
 * hidden by the P08 LG publication gate until release is confirmed).
 */
public final class DecisionCardProjection {
    public static final String SIMULATOR = "SIMULATOR", LG_REFERENCE = "LG_REFERENCE";
    static final String Q_WHEN = "언제 여는 것이 좋은가(기간)", Q_GOAL = "목표 인원을 달성할 수 있나",
            Q_LENGTH = "기간을 늘리거나 줄이면", Q_WEEKDAY = "어느 요일에 힘을 줄까(주중/주말)",
            Q_WHO = "누가 올까 / 목표층 규모", Q_WHERE = "어디에·무엇으로 알릴까";
    private static final Set<String> RANK_LABELS = Set.of("순위 신뢰 가능", "우세 가능성", "차이 불확실", "전시별 순위 미검증");
    private static final String NUM = "([0-9][0-9,]*(?:\\.[0-9]+)?)";
    private static final Pattern WHEN = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})~(\\d{4}-\\d{2}-\\d{2})가 (?:총 예상 관람객|목표층 참고값|프로그램 증가분|예상 전시 참여자) 기준 ([+-]\\d+)%");
    private static final Pattern GOAL = Pattern.compile("(총 관람객|목표층 인원|전시 참여자) " + NUM + "명 목표 → 달성 확률 약 " + NUM
            + "% \\((달성 가능성 높음|반반|달성 어려움), 예측 " + NUM + "명\\)");
    private static final Pattern EXTEND = Pattern.compile("(\\d+)주 연장 시 ([+-]\\d+)%\\(" + NUM + "명\\), (.+)");
    private static final Pattern SHRINK = Pattern.compile("(\\d+)주 단축 시 ([+-]\\d+)%");
    private static final Pattern WEEKDAY = Pattern.compile("평일을 하루 더 쉰다면 (월|화|수|목|금|토|일)요일 손실이 가장 작음\\(하루 약 " + NUM + "명\\)");
    private static final Pattern WHO = Pattern.compile("목표층 약 " + NUM + "명\\(비중 " + NUM + "%\\)(?: · 가장 많이 올 층: (.+))?");
    private static final Pattern SEGMENT = Pattern.compile("(.+)\\(" + NUM + "%\\)");
    private static final Pattern DISTRICT = Pattern.compile("([가-힣]{1,12}[구시군]) " + NUM + "%");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private DecisionCardProjection() { }

    /**
     * @param raw            Python {@code decision_card} (any shape)
     * @param publicBlocks   blocks that already passed their own allowlists (L1 insights + L2 extensions, same result)
     * @param referenceDate  forecast date; suggestions starting before it are withheld
     * @return the reviewed card, or {@code null} when no row can be published (caller keeps the block withheld)
     */
    public static ObjectNode project(JsonNode raw, JsonNode publicBlocks, LocalDate referenceDate) {
        return project(raw, publicBlocks, referenceDate, false);
    }

    /**
     * @param segmentsLowSample segments was withheld as {@code WITHHELD_LOW_SAMPLE}: the "누가 올까" row (sex/age composition %
     *                          and the target-audience size built on it) and every other {@code LG_REFERENCE} row built on the
     *                          same sample (목표층 기간/목표/기간 길이) are dropped even if they would otherwise cross-check.
     *                          "어디에 알릴까" (LG catchment, not sex/age) is kept.
     */
    public static ObjectNode project(JsonNode raw, JsonNode publicBlocks, LocalDate referenceDate, boolean segmentsLowSample) {
        if (raw == null || !raw.isObject() || referenceDate == null || !"A".equals(raw.path("tier").asString(""))) return null;
        JsonNode rows = raw.path("rows");
        if (!rows.isArray() || rows.size() > 12) return null;
        var kept = new ArrayList<ObjectNode>();
        for (JsonNode row : rows) {
            ObjectNode out;
            if (segmentsLowSample && Q_WHO.equals(row.path("question").asString(""))) continue;
            try { out = row(row, publicBlocks, referenceDate); } catch (RuntimeException unreviewed) { out = null; }
            if (out != null && segmentsLowSample && lgDerived(out) && !Q_WHERE.equals(out.path("question").asString(""))) out = null;
            if (out != null) kept.add(out);
        }
        if (kept.isEmpty()) return null;
        var card = JSON.createObjectNode();
        card.put("tier", "A");
        card.put("reference_date", referenceDate.toString());
        ArrayNode list = card.putArray("rows");
        kept.forEach(list::add);
        return card;
    }

    /** Stored value must be exactly what {@link #project} returns for it (no extra fields, no edited numbers). */
    public static boolean validStored(JsonNode stored, JsonNode publicBlocks) { return validStored(stored, publicBlocks, false); }

    public static boolean validStored(JsonNode stored, JsonNode publicBlocks, boolean segmentsLowSample) {
        try {
            if (stored == null || !stored.isObject()) return false;
            var names = new java.util.HashSet<String>(); stored.propertyNames().forEach(names::add);
            if (!names.equals(Set.of("tier", "reference_date", "rows"))) return false;
            for (JsonNode r : stored.path("rows")) {
                var keys = new java.util.HashSet<String>(); r.propertyNames().forEach(keys::add);
                if (!Set.of("question", "answer", "basis", "reliability").containsAll(keys)) return false;
            }
            var again = project(stored, publicBlocks, LocalDate.parse(stored.path("reference_date").asString()), segmentsLowSample);
            return again != null && JSON.readTree(again.toString()).equals(JSON.readTree(stored.toString()));
        } catch (RuntimeException e) { return false; }
    }

    /** Rows a hidden LG publication gate must drop. */
    public static boolean lgDerived(JsonNode row) { return LG_REFERENCE.equals(row.path("basis").asString("")); }

    private static ObjectNode row(JsonNode row, JsonNode b, LocalDate ref) {
        String q = row.path("question").asString(""), a = row.path("answer").asString("");
        if (a.isEmpty() || a.length() > 400) return null;
        return switch (q) {
            case Q_WHEN -> when(a, row.path("reliability").asString(""), b.path("best_windows"), ref);
            case Q_GOAL -> goal(a, b.path("goal_probability"));
            case Q_LENGTH -> length(a, b.path("duration_options"));
            case Q_WEEKDAY -> weekday(a, b.path("weekday_contribution"));
            case Q_WHO -> who(a, b.path("simulation.target_audience"), b.path("segments"));
            case Q_WHERE -> where(a, b.path("simulation.lgu_insights"));
            default -> null; // incl. barrier/interview row: always withheld
        };
    }

    private static ObjectNode when(String a, String reliability, JsonNode bw, LocalDate ref) {
        JsonNode top = bw.path("top").path(0);
        String objective=bw.path("objective").asString("");
        if (!Set.of("with_program","target","delta","program_participants").contains(objective) || !top.isObject()) return null;
        if(!a.equals("현재안 유지 가능")&&!a.contains(switch(objective){case "program_participants"->"예상 전시 참여자 기준";case "target"->"목표층 참고값 기준";case "delta"->"프로그램 증가분 기준";default->"총 예상 관람객 기준";}))return null;
        if (!RANK_LABELS.contains(reliability) || !reliability.equals(top.path("reliability").asString(""))) return null;
        BigDecimal gap = top.path("vs_current_pct").decimalValue();
        if (a.equals("현재안 유지 가능")) {
            if (gap.compareTo(BigDecimal.TEN) >= 0) return null;
        } else {
            Matcher m = full(WHEN, a);
            if (m == null || gap.compareTo(BigDecimal.TEN) < 0) return null;
            if (!m.group(1).equals(top.path("start_date").asString()) || !m.group(2).equals(top.path("end_date").asString())) return null;
            if (LocalDate.parse(m.group(1)).isBefore(ref)) return null; // past date: misleading, withhold
            if (new BigDecimal(m.group(3)).subtract(gap).abs().compareTo(new BigDecimal("0.5")) > 0) return null;
        }
        return out(Q_WHEN, a, objective.equals("target")?LG_REFERENCE:SIMULATOR).put("reliability", reliability);
    }

    private static ObjectNode goal(String a, JsonNode gp) {
        Matcher m = full(GOAL, a);
        if (m == null || !gp.isObject()) return null;
        if (!m.group(1).equals(gp.path("what").asString()) || !m.group(4).equals(gp.path("reading").asString())) return null;
        if (!same(m.group(2), gp.path("goal")) || !same(m.group(3), gp.path("probability_pct")) || !same(m.group(5), gp.path("predicted"))) return null;
        return out(Q_GOAL, a, m.group(1).equals("목표층 인원") ? LG_REFERENCE : SIMULATOR); // "ECE" claim dropped
    }

    private static ObjectNode length(String a, JsonNode du) {
        JsonNode options = du.path("options");
        if (!Set.of("총 관람객","목표층 인원").contains(du.path("what").asString("")) || !options.isArray()) return null;
        if(du.has("goal_advice")&&a.equals(du.path("goal_advice").asString())&&PythonAiInsights.validDurationAdvice(du,a))return out(Q_LENGTH,a,du.path("what").asString().equals("목표층 인원")?LG_REFERENCE:SIMULATOR);
        JsonNode ext = null, shr = null;
        for (JsonNode o : options) {
            long d = o.path("change_days").asLong();
            if (d > 0 && ext == null) ext = o;
            if (d < 0) shr = o;
        }
        var parts = new ArrayList<>(List.of(a.split(" / ", -1)));
        int expected = (ext != null ? 1 : 0) + (shr != null ? 1 : 0);
        if (expected == 0 || parts.size() != expected) return null; // goal_advice (free text) or other shape
        int i = 0;
        if (ext != null) {
            Matcher m = full(EXTEND, parts.get(i++));
            if (m == null || Long.parseLong(m.group(1)) != Math.floorDiv(ext.path("change_days").asLong(), 7)
                    || !near(m.group(2), ext.path("change_pct")) || !same(m.group(3), ext.path("visitors"))
                    || !m.group(4).equals(ext.path("reading").asString(""))) return null;
        }
        if (shr != null) {
            Matcher m = full(SHRINK, parts.get(i));
            if (m == null || Long.parseLong(m.group(1)) != Math.floorDiv(-shr.path("change_days").asLong(), 7)
                    || !near(m.group(2), shr.path("change_pct"))) return null;
        }
        return out(Q_LENGTH, a, SIMULATOR); // reliability (includes model note/claims) dropped
    }

    private static ObjectNode weekday(String a, JsonNode wd) {
        Matcher m = full(WEEKDAY, a); // a target-audience (LG) suggestion makes the sentence longer -> withheld
        if (m == null || !m.group(1).equals(wd.path("least_loss_weekday").asString(""))
                || !same(m.group(2), wd.path("least_loss_per_closure_day"))) return null;
        return out(Q_WEEKDAY, a, SIMULATOR);
    }

    private static ObjectNode who(String a, JsonNode ta, JsonNode seg) {
        Matcher m = full(WHO, a);
        JsonNode vw = ta.path("visitor_weighted");
        if (m == null || !vw.isObject() || !same(m.group(1), vw.path("with_program")) || !same(m.group(2), vw.path("share_pct"))) return null;
        if (m.group(3) != null) {
            JsonNode top = seg.path("top");
            String[] items = m.group(3).split(", ");
            if (!top.isArray() || items.length != Math.min(3, top.size())) return null;
            for (int k = 0; k < items.length; k++) {
                Matcher s = full(SEGMENT, items[k]);
                if (s == null || !s.group(1).equals(top.get(k).path("segment").asString())
                        || !same(s.group(2), top.get(k).path("expected_visitor_share_pct"))) return null;
            }
        }
        return out(Q_WHO, a, LG_REFERENCE);
    }

    private static ObjectNode where(String a, JsonNode lg) {
        if (!a.startsWith("핵심 배후지 ")) return null;
        String[] items = a.substring("핵심 배후지 ".length()).split(", ");
        JsonNode top = lg.path("catchment").path("top_districts");
        if (!top.isArray() || items.length != Math.min(3, top.size()) || items.length == 0) return null;
        for (int k = 0; k < items.length; k++) { // weekend origins / under-reached districts are not public: whole row withheld
            Matcher d = full(DISTRICT, items[k]);
            if (d == null || !d.group(1).equals(top.get(k).path("district").asString()) || !same(d.group(2), top.get(k).path("share_pct"))) return null;
        }
        return out(Q_WHERE, a, LG_REFERENCE);
    }

    private static ObjectNode out(String q, String a, String basis) {
        var o = JSON.createObjectNode(); o.put("question", q); o.put("answer", a); o.put("basis", basis); return o;
    }
    private static Matcher full(Pattern p, String s) { Matcher m = p.matcher(s); return m.matches() ? m : null; }
    private static boolean same(String text, JsonNode n) {
        return n != null && n.isNumber() && new BigDecimal(text.replace(",", "")).compareTo(n.decimalValue()) == 0;
    }
    /** Python formats a rounded value with "%+.0f"; accept only that rounding of the public value. */
    private static boolean near(String text, JsonNode n) {
        return n != null && n.isNumber() && new BigDecimal(text).subtract(n.decimalValue()).abs().compareTo(new BigDecimal("0.5")) <= 0;
    }
}
