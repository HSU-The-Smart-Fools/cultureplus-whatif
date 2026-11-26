package com.whatif.simulation.result;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

/**
 * P08 publication gate for LG U+ derived reference analysis. Applied only when the result is read; the stored
 * result (DB) is never changed, so turning publication on later shows the same stored, already-allowlisted values.
 *
 * <p>Hidden while {@code whatif.ai.lg-insights.public-release=false} (default): the public release of LG U+ aggregate
 * data has not been confirmed. Hidden means: the block is left out and its availability reason becomes the existing
 * code {@link #REASON}, which the frontend already explains as "LG U+ 데이터 공개 승인 전이라 보류 중입니다".
 *
 * <ul>
 *   <li>{@code segments}, {@code simulation.target_audience}, {@code simulation.lgu_insights}: LG U+ composition/catchment</li>
 *   <li>{@code goal_probability} only when its target is the LG-weighted "목표층 인원" (the "총 관람객" goal is model-only)</li>
 *   <li>{@code recommended_plan.result.*.target_visitors} (LG-weighted target count), and the plan's
 *       {@code goal_probability_pct} when that goal is "목표층 인원"</li>
 * </ul>
 * decision_card: rows whose basis is LG U+ reference ({@code LG_REFERENCE}) are left out; the whole block when no
 * simulator-only row remains. Visitor prediction, Before/After, weekly values, model-only analyses and interview are untouched.
 * No value is computed, rounded or replaced: fields are only omitted.
 */
public final class LgInsightPublication {
    public static final String REASON = "WITHHELD_CONFIDENTIAL_OR_MIXED_PROVENANCE";
    static final List<String> LG_BLOCKS = List.of("segments", "simulation.target_audience", "simulation.lgu_insights");
    /** adopted(채택 기능) 안의 LG U+ 기반 항목: 붐비는 날(LG 패턴 결합·시간대), 홍보 우선 지역, 지역 분포 */
    static final List<String> ADOPTED_LG = List.of("busy_days", "promotion_districts", "region_distribution");
    static final String TARGET_GOAL = "목표층 인원";
    static final String LG_ROW_BASIS = com.whatif.aiclient.model.DecisionCardProjection.LG_REFERENCE;

    private final boolean publicRelease;

    public LgInsightPublication(boolean publicRelease) { this.publicRelease = publicRelease; }

    public boolean publicRelease() { return publicRelease; }

    /** Returns {@code stored} itself when nothing is hidden; otherwise a filtered deep copy. */
    public JsonNode apply(JsonNode stored) {
        if (publicRelease || stored == null || !stored.isObject()) return stored;
        JsonNode identity = stored.has("compatibility_result") ? stored.get("compatibility_result") : stored;
        JsonNode extension = identity.path("ai_insights").path("extensions");
        JsonNode l1=identity.path("ai_insights").path("blocks");
        if (!extension.path("blocks").isObject() || !extension.path("availability").isObject()){
            if(!targetWindows(l1)&&!targetDuration(l1))return stored;
            var filtered=(ObjectNode)stored.deepCopy();var base=filtered.has("compatibility_result")?filtered.get("compatibility_result"):filtered;var insight=(ObjectNode)base.get("ai_insights");
            if(targetWindows(l1))withhold((ObjectNode)insight.get("blocks"),(ObjectNode)insight.get("availability"),"best_windows");
            if(targetDuration(l1))withhold((ObjectNode)insight.get("blocks"),(ObjectNode)insight.get("availability"),"duration_options");return filtered;
        }
        if (!hasLgContent(extension.path("blocks"))&&!targetWindows(l1)&&!targetDuration(l1)) return stored;

        ObjectNode copy = (ObjectNode) stored.deepCopy();
        ObjectNode target = (ObjectNode) (copy.has("compatibility_result") ? copy.get("compatibility_result") : copy);
        ObjectNode ext = (ObjectNode) target.get("ai_insights").get("extensions");
        ObjectNode blocks = (ObjectNode) ext.get("blocks");
        ObjectNode availability = (ObjectNode) ext.get("availability");
        ObjectNode insight=(ObjectNode)target.get("ai_insights");
        if(targetWindows(l1))withhold((ObjectNode)insight.get("blocks"),(ObjectNode)insight.get("availability"),"best_windows");
        if(targetDuration(l1))withhold((ObjectNode)insight.get("blocks"),(ObjectNode)insight.get("availability"),"duration_options");

        for (String key : LG_BLOCKS) withhold(blocks, availability, key);
        if (blocks.path("adopted").get("features") instanceof ObjectNode af)
            for (String key : ADOPTED_LG) if (af.remove(key) != null) af.putObject(key).put("status", "WITHHELD").put("reason_code", REASON);
        boolean targetGoal = TARGET_GOAL.equals(blocks.path("goal_probability").path("what").asString(""));
        if (targetGoal) withhold(blocks, availability, "goal_probability");
        if (blocks.path("decision_card").path("rows") instanceof tools.jackson.databind.node.ArrayNode rows) {
            for (int i = rows.size() - 1; i >= 0; i--) if (lgRow(rows.get(i))) rows.remove(i);
            if (rows.isEmpty()) withhold(blocks, availability, "decision_card");
        }

        if (blocks.get("recommended_plan") instanceof ObjectNode recommendation) recommendation.remove("lg_comparison");
        JsonNode plan = blocks.path("recommended_plan").path("result");
        if (plan.isObject()) {
            for (String side : List.of("current", "recommended")) {
                if (!(plan.get(side) instanceof ObjectNode row)) continue;
                row.remove("target_visitors");
                if (targetGoal) row.remove("goal_probability_pct");
            }
        }
        return copy;
    }

    private static boolean hasLgContent(JsonNode blocks) {
        if (blocks.path("recommended_plan").has("lg_comparison")) return true;
        for (String key : LG_BLOCKS) if (blocks.has(key)) return true;
        for (String key : ADOPTED_LG) if (blocks.path("adopted").path("features").path(key).path("status").asString("").equals("OK")) return true;
        if (TARGET_GOAL.equals(blocks.path("goal_probability").path("what").asString(""))) return true;
        JsonNode plan = blocks.path("recommended_plan").path("result");
        for (String side : List.of("current", "recommended")) if (plan.path(side).has("target_visitors")) return true;
        for (JsonNode row : blocks.path("decision_card").path("rows")) if (lgRow(row)) return true;
        return false;
    }

    private static boolean lgRow(JsonNode row) { return LG_ROW_BASIS.equals(row.path("basis").asString("")); }
    private static boolean targetWindows(JsonNode blocks){return "target".equals(blocks.path("best_windows").path("objective").asString());}
    private static boolean targetDuration(JsonNode blocks){return "목표층 인원".equals(blocks.path("duration_options").path("what").asString());}

    private static void withhold(ObjectNode blocks, ObjectNode availability, String key) {
        if (blocks.remove(key) != null) availability.put(key, REASON);
    }
}
