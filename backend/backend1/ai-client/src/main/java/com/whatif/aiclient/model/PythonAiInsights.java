package com.whatif.aiclient.model;

import com.whatif.aiclient.api.ExpectedRun;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/** Reviewed leaf allowlist. Never stores raw AI output, LG segments, prose, paths or model internals. */
public final class PythonAiInsights {
    public static final String PUBLIC_VERSION = "1.4.0-python-sync-compat.2";
    public static final String VERSION = "python-ai-insights.1";
    public static final String INTERNAL_KEY = "_ai_insights";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> BLOCKS = List.of("explain", "sensitivity", "checks", "weekday_contribution",
            "best_windows", "duration_options", "uncertainty");
    private static final Set<String> CHECK_CODES = Set.of("OPERATING_DAYS", "SCHEDULE_OVERLAP", "SCHEDULE_GAP",
            "CROWDING", "HOLIDAYS", "SHORT_PERIOD", "FACILITY_EVENTS", "LAST_YEAR_BIG_EVENT", "DISTRICT_EVENTS");
    private PythonAiInsights() { }

    public static Map<String,Object> attach(ExpectedRun ex, JsonNode result, Map<String,Object> prediction) {
        var out = new LinkedHashMap<>(prediction);
        out.put("transport_contract", PUBLIC_VERSION);
        out.put(INTERNAL_KEY, JSON.convertValue(extract(result, ex.scenario().startDate().toString(), ex.scenario().endDate().toString()), Map.class));
        return out;
    }

    public static Map<String,Object> core(Map<String,Object> prediction) {
        var out = new LinkedHashMap<>(prediction);
        out.remove(INTERNAL_KEY);
        out.put("transport_contract", PythonSyncCompatibility.VERSION);
        return out;
    }

    public static ObjectNode extract(JsonNode result, String start, String end) {
        var out = JSON.createObjectNode();
        out.put("contract_version", VERSION);
        out.put("source", "PYTHON_V3_2_REPORTED_NOT_BACKEND_VALIDATED");
        out.put("independently_verified", false);
        out.put("schedule_interval_validated", false);
        out.put("requested_start_date", LocalDate.parse(start).toString());
        out.put("requested_end_date", LocalDate.parse(end).toString());
        var blocks = out.putObject("blocks");
        var availability = out.putObject("availability");
        for (String key : BLOCKS) {
            JsonNode source = key.equals("uncertainty") ? result.path("simulation").path(key) : result.path(key);
            if (source.isMissingNode() || source.isNull()) { availability.put(key, "NOT_RETURNED"); continue; }
            try {
                ObjectNode projected = project(key, source);
                blocks.set(key, projected);
                availability.put(key, "PROVIDED_ALLOWLISTED_FIELDS_ONLY");
            } catch (RuntimeException e) { availability.put(key, "WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE"); }
        }
        for (String key : List.of("segments", "simulation.target_audience", "simulation.lgu_insights", "decision_card", "recommended_plan"))
            availability.put(key, "WITHHELD_CONFIDENTIAL_OR_MIXED_PROVENANCE");
        availability.put("goal_probability", "WITHHELD_UNSUPPORTED_PUBLIC_GOAL_INPUT");
        availability.put("interview", "DISABLED_NO_EXTERNAL_LLM");
        availability.put("notices", "WITHHELD_UNREVIEWED_FREE_TEXT");
        return out;
    }

    private static ObjectNode project(String key, JsonNode n) {
        if (!n.isObject()) bad();
        var o = JSON.createObjectNode();
        switch (key) {
            case "explain" -> {
                status(n,o); numbers(n,o,"baseline","with_program");
                var rows=o.putArray("drivers");
                for(var r:array(n,"drivers",20)) {
                    var x=rows.addObject(); choice(r,x,"driver",Set.of("공휴일·연휴","방학","날씨(기온·강수·눈)","주말 효과","신규 프로그램(전시 효과)"));
                    numbers(r,x,"visitors","pct_of_baseline");
                }
            }
            case "sensitivity" -> {
                status(n,o); choice(n,o,"robustness",Set.of("높음","보통","낮음")); numbers(n,o,"max_min_spread_pct");
                var rows=o.putArray("scenarios");
                for(var r:array(n,"scenarios",20)) {
                    var x=rows.addObject();
                    String label=text(r,"scenario");
                    if(!Set.of("기준(평년 날씨)","기온 +3°C(폭염·따뜻한 겨울)","기온 -3°C(한파·선선한 여름)","강수 2배(장마·궂은 날 많음)").contains(label)
                            && !label.matches("전시 효과 [하상]한\\(재현오차 [-+]\\d+%p\\)")) bad();
                    x.put("scenario",label); numbers(r,x,"baseline","with_program","delta_pct","vs_base_pct");
                }
            }
            case "checks" -> {
                status(n,o); var rows=o.putArray("items");
                for(var r:array(n,"items",30)) {var x=rows.addObject(); choice(r,x,"level",Set.of("OK","INFO","WARN")); choice(r,x,"code",CHECK_CODES);}
                // message may quote event records: no raw prose crosses this boundary.
            }
            case "weekday_contribution" -> {
                var rows=o.putArray("rows");
                for(var r:array(n,"rows",7)) {var x=rows.addObject(); choice(r,x,"weekday",Set.of("월","화","수","목","금","토","일")); numbers(r,x,"days","visitors","share_pct","per_day");}
                nullableChoice(n,o,"least_loss_weekday",Set.of("월","화","수","목","금","토","일"));
                nullableNumber(n,o,"least_loss_per_closure_day"); nullableNumber(n,o,"weekend_vs_weekday_per_day");
                // target_per_day is LG-derived and is deliberately excluded.
            }
            case "best_windows" -> {
                status(n,o); choice(n,o,"objective",Set.of("with_program")); numbers(n,o,"n_candidates");
                var current=o.putObject("current"); date(n.path("current"),current,"start_date"); numbers(n.path("current"),current,"value");
                var rows=o.putArray("top");
                for(var r:array(n,"top",10)) {var x=rows.addObject(); dates(r,x,"start_date","end_date"); numbers(r,x,"operating_days","baseline_visitors","with_program_visitors","delta_pct","objective_value","vs_current_pct");}
            }
            case "duration_options" -> {
                choice(n,o,"what",Set.of("총 관람객"));
                var current=o.putObject("current"); date(n.path("current"),current,"end_date"); numbers(n.path("current"),current,"operating_days","visitors","daily_avg");
                var rows=o.putArray("options");
                for(var r:array(n,"options",8)) {var x=rows.addObject(); date(r,x,"end_date"); numbers(r,x,"change_days","operating_days","visitors","change_pct","proportional_rule_pct","added_days_per_day","added_days_vs_current_avg");}
                // Nested probabilities, calibration claims and advisory prose are not forwarded.
            }
            case "uncertainty" -> {
                pair(n,o,"baseline_80"); pair(n,o,"with_program_80");
                // Only v2's period-total 80% quantiles have reviewed meaning. No fallback inference.
                var calibration=n.path("calibration");
                if(!calibration.path("nominal").isNumber() || calibration.path("nominal").decimalValue().compareTo(new BigDecimal("0.8"))!=0
                        || !text(calibration,"level").matches("(SeMA|NMK)_\\d+d")
                        || !text(calibration,"method").equals("split-conformal, 기간 길이별 log(실측/예측) 분위수 (v2)")) bad();
                o.put("nominal_level_reported",calibration.path("nominal").decimalValue());
                o.put("scope","REQUEST_PERIOD_TOTAL_OPERATING_DAYS"); o.put("unit","PERSONS");
            }
            default -> bad();
        }
        return o;
    }

    /** Persisted JSON must contain exactly our projection and fixed disclosures, never unreviewed fields. */
    public static void validateStored(JsonNode insight) {
        if(insight==null || !insight.isObject()) bad();
        var source=JSON.createObjectNode(); source.putObject("simulation");
        var blocks=insight.path("blocks"); if(!blocks.isObject()) bad();
        var reconstructed=JSON.createObjectNode();
        for(String key:BLOCKS) {
            if(!blocks.has(key)) continue;
            JsonNode n=blocks.get(key);
            if(key.equals("uncertainty")) {
                var raw=((ObjectNode)n).deepCopy(); raw.remove(List.of("nominal_level_reported","scope","unit"));
                var cal=raw.putObject("calibration"); cal.put("nominal",0.8); cal.put("level","SeMA_14d");
                cal.put("method","split-conformal, 기간 길이별 log(실측/예측) 분위수 (v2)");
                if(!equivalent(project(key,raw),n)) bad();
            } else if(!equivalent(project(key,n),n)) bad();
            reconstructed.set(key,n);
        }
        if(!reconstructed.equals(blocks)) bad();
        var expected=extract(source,text(insight,"requested_start_date"),text(insight,"requested_end_date"));
        expected.set("blocks",blocks);
        var availability=insight.path("availability");
        for(String key:BLOCKS) {
            String reason=availability.path(key).asString();
            if(blocks.has(key)) {if(!reason.equals("PROVIDED_ALLOWLISTED_FIELDS_ONLY")) bad();}
            else if(!Set.of("NOT_RETURNED","WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE").contains(reason)) bad();
            ((ObjectNode)expected.get("availability")).put(key,reason);
        }
        if(!equivalent(expected,insight)) bad();
        if(LocalDate.parse(text(insight,"requested_end_date")).isBefore(LocalDate.parse(text(insight,"requested_start_date")))) bad();
    }
    private static boolean equivalent(JsonNode a,JsonNode b){return JSON.readTree(a.toString()).equals(JSON.readTree(b.toString()));}
    private static void status(JsonNode n,ObjectNode o){choice(n,o,"status",Set.of("COMPLETED"));}
    private static String text(JsonNode n,String k){var v=n.path(k);if(!v.isString()||v.asString().length()>100)bad();return v.asString();}
    private static void choice(JsonNode n,ObjectNode o,String k,Set<String> values){String v=text(n,k);if(!values.contains(v))bad();o.put(k,v);}
    private static void nullableChoice(JsonNode n,ObjectNode o,String k,Set<String> values){if(n.path(k).isNull())o.putNull(k);else choice(n,o,k,values);}
    private static void numbers(JsonNode n,ObjectNode o,String... keys){for(String k:keys){var v=n.path(k);number(v);o.set(k,v);}}
    private static void nullableNumber(JsonNode n,ObjectNode o,String k){if(n.path(k).isNull())o.putNull(k);else numbers(n,o,k);}
    private static void number(JsonNode v){if(!v.isNumber()||v.decimalValue().precision()>18||Math.abs(v.decimalValue().scale())>8||v.decimalValue().abs().compareTo(new BigDecimal("1000000000000000"))>0)bad();}
    private static void pair(JsonNode n,ObjectNode o,String k){var a=n.path(k);if(!a.isArray()||a.size()!=2)bad();number(a.get(0));number(a.get(1));if(a.get(0).decimalValue().signum()<0||a.get(0).decimalValue().compareTo(a.get(1).decimalValue())>0)bad();o.set(k,a);}
    private static JsonNode array(JsonNode n,String k,int max){var a=n.path(k);if(!a.isArray()||a.size()>max)bad();return a;}
    private static void date(JsonNode n,ObjectNode o,String k){String s=text(n,k);if(!LocalDate.parse(s).toString().equals(s))bad();o.put(k,s);}
    private static void dates(JsonNode n,ObjectNode o,String... keys){for(String k:keys)date(n,o,k);}
    private static void bad(){throw new IllegalArgumentException("Unreviewed AI insight shape");}
}
