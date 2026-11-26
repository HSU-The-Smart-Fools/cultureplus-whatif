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
            "best_windows", "duration_options", "uncertainty", "notices");
    private static final Set<String> CHECK_CODES = Set.of("OPERATING_DAYS", "SCHEDULE_OVERLAP", "SCHEDULE_GAP",
            "CROWDING", "HOLIDAYS", "SHORT_PERIOD", "FACILITY_EVENTS", "LAST_YEAR_BIG_EVENT", "DISTRICT_EVENTS",
            "BLOCKBUSTER_POTENTIAL"); // v5.1 AI 참고 등급(코드만 공개, AI 문장은 넘기지 않음)
    private static final Set<String> LOW_SAMPLE_BLOCKS = Set.of("best_windows", "duration_options");
    private PythonAiInsights() { }

    public static Map<String,Object> attach(ExpectedRun ex, JsonNode result, Map<String,Object> prediction) {
        var out = new LinkedHashMap<>(prediction);
        out.put("transport_contract", PUBLIC_VERSION);
        var insight=extract(result, ex.scenario().startDate().toString(), ex.scenario().endDate().toString());
        if(ex.scenario().aiOptions()!=null){insight.put("contract_version","python-ai-insights.2");insight.set("extensions",PythonAiExtensions.extract(result,ex.scenario().aiOptions(),insight.path("blocks"),ex.forecastOrigin()));}
        out.put(INTERNAL_KEY, JSON.convertValue(insight, Map.class));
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
                JsonNode projected = project(key, source);
                blocks.set(key, projected);
                availability.put(key, "PROVIDED_ALLOWLISTED_FIELDS_ONLY");
            } catch (RuntimeException e) { availability.put(key, key.equals("notices")?"WITHHELD_UNREVIEWED_FREE_TEXT":"WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE"); }
        }
        // segments.sample_quality=LOW: "목표층" variants are built on that LG sex/age sample -> withheld (v1 and v2).
        // sample_quality itself is not stored (segments never crosses this contract). Earlier withheld reasons are kept.
        JsonNode quality = result.path("segments").path("sample_quality");
        if (quality.isString() && "LOW".equals(quality.asString())) {
            if ("target".equals(blocks.path("best_windows").path("objective").asString(""))) withholdLow(blocks, availability, "best_windows");
            if ("목표층 인원".equals(blocks.path("duration_options").path("what").asString(""))) withholdLow(blocks, availability, "duration_options"); // incl. goal_advice
        }
        for (String key : List.of("segments", "simulation.target_audience", "simulation.lgu_insights", "decision_card", "recommended_plan"))
            availability.put(key, "WITHHELD_CONFIDENTIAL_OR_MIXED_PROVENANCE");
        availability.put("goal_probability", "WITHHELD_UNSUPPORTED_PUBLIC_GOAL_INPUT");
        availability.put("interview", "DISABLED_NO_EXTERNAL_LLM");
        return out;
    }

    private static JsonNode project(String key, JsonNode n) {
        if(key.equals("notices"))return safeNotices(n);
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
                for(var r:array(n,"items",30)) {var x=rows.addObject(); choice(r,x,"level",Set.of("OK","INFO","WARN")); choice(r,x,"code",CHECK_CODES);
                    if("BLOCKBUSTER_POTENTIAL".equals(x.path("code").asString())&&(r.has("scenario_participants")||r.has("scenario_multiplier"))) scenario(r,x);}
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
                status(n,o); choice(n,o,"objective",Set.of("with_program","target","delta","program_participants")); numbers(n,o,"n_candidates");
                var current=o.putObject("current"); date(n.path("current"),current,"start_date"); numbers(n.path("current"),current,"value");
                var rows=o.putArray("top");
                for(var r:array(n,"top",10)) {var x=rows.addObject(); dates(r,x,"start_date","end_date"); numbers(r,x,"operating_days","baseline_visitors","with_program_visitors","delta_pct","objective_value","vs_current_pct"); if(r.has("reliability"))choice(r,x,"reliability",Set.of("순위 신뢰 가능","우세 가능성","차이 불확실","전시별 순위 미검증"));}
            }
            case "duration_options" -> {
                choice(n,o,"what",Set.of("총 관람객","목표층 인원","전시 참여자"));
                var current=o.putObject("current"); date(n.path("current"),current,"end_date"); numbers(n.path("current"),current,"operating_days","visitors","daily_avg");
                optionalProbability(n.path("current"),current);
                var rows=o.putArray("options");
                for(var r:array(n,"options",8)) {var x=rows.addObject(); date(r,x,"end_date"); numbers(r,x,"change_days","operating_days","visitors","change_pct","proportional_rule_pct","added_days_per_day","added_days_vs_current_avg");
                    optionalProbability(r,x);
                    if ("전시 참여자".equals(o.path("what").asString())) {choice(r,x,"reliability",Set.of("전시별 순위 미검증"));choice(r,x,"reading",Set.of("전시 참여자 추정"));continue;}
                    if(r.has("reliability"))patternText(r,x,"reliability","(?:판단 신뢰 높음|우세 가능성|약한 경향)\\(검증 적중 (?:100|[0-9]{1,2})%\\)|운영일 수에 거의 비례\\(효율 차이 판단 불가\\)");
                    if(r.has("reading"))patternText(r,x,"reading","(?:늘어나는 기간|빠지는 기간)이 현재 평균보다 (?:붐빔|한산함|비슷함)(?: → (?:연장 효율 좋음|연장 효율 낮음|단축 손실 큼|단축 손실 작음))? \\(하루 -?[0-9,]{1,15}명 vs 현재 평균 [0-9,]{1,15}명\\)");}
                if(n.has("goal")){numbers(n,o,"goal");if(!n.path("goal").isIntegralNumber()||n.path("goal").asLong()<1||n.path("goal").asLong()>1_000_000_000)bad();}
                if(n.has("goal_advice")&&n.has("goal")){String advice=n.path("goal_advice").asString();if(!validDurationAdvice(o,advice))bad();o.put("goal_advice",advice);}
                // Only cross-checked probability advice is public; model accuracy claims stay excluded.
            }
            case "uncertainty" -> {
                pair(n,o,"baseline_80"); pair(n,o,"with_program_80");
                // Only v2's period-total 80% quantiles have reviewed meaning. No fallback inference.
                var calibration=n.path("calibration");
                if(!calibration.path("nominal").isNumber() || calibration.path("nominal").decimalValue().compareTo(new BigDecimal("0.8"))!=0
                        || !text(calibration,"level").matches("(SeMA|NMK|SAC)_\\d+d")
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
        if(insight!=null&&"python-ai-insights.2".equals(insight.path("contract_version").asString())){
            var legacy=((ObjectNode)insight).deepCopy();legacy.remove("extensions");legacy.put("contract_version",VERSION);
            PythonAiExtensions.validateLowSampleInsights(insight); // allows WITHHELD_LOW_SAMPLE on L1 only under a LOW segments reason
            validateStored(legacy);PythonAiExtensions.validateStored(insight.path("extensions"),insight.path("blocks"));return;
        }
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
            else if(!Set.of("NOT_RETURNED","WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE").contains(reason)
                    && !(key.equals("notices")&&reason.equals("WITHHELD_UNREVIEWED_FREE_TEXT"))
                    && !(LOW_SAMPLE_BLOCKS.contains(key)&&reason.equals(PythonAiExtensions.WITHHELD_LOW_SAMPLE))) bad(); // v1 has no LOW evidence: only absent target-capable L1 blocks
            ((ObjectNode)expected.get("availability")).put(key,reason);
        }
        if(!equivalent(expected,insight)) bad();
        if(LocalDate.parse(text(insight,"requested_end_date")).isBefore(LocalDate.parse(text(insight,"requested_start_date")))) bad();
    }
    private static JsonNode safeNotices(JsonNode n){
        if(!n.isArray()||n.size()>20)bad();var out=JSON.createArrayNode();
        for(var v:n){
            if(!v.isString()||v.asString().length()>1000)bad();String text=v.asString();
            if(text.startsWith("지정 휴관일: ")){
                String dates=text.substring("지정 휴관일: ".length());
                if(!dates.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}(?:, [0-9]{4}-[0-9]{2}-[0-9]{2})*"))bad();
                for(String date:dates.split(", "))java.time.LocalDate.parse(date);
            } else if(!Set.of("미래 예측은 과거 관람 패턴과 평년 날씨에 기반한 참고값입니다. 장기 예측 정확도는 검증되지 않았습니다.","목표를 해석하지 못해 총 관람객 기준으로 계산합니다(예: '20대', '가족', '시니어', '전시 효과 극대화').",
                    "비율 목표(예: 10% 증가)는 비교할 기준 실적이 필요해 반영하지 않았습니다 — 목표 인원(예: '3만 명')으로 입력하면 달성 확률을 계산합니다.").contains(text))bad();
            out.add(text);
        }return out;
    }
    static boolean validDurationAdvice(JsonNode n,String advice){String expected=durationAdvice(n);return advice.equals(expected)||advice.equals(expected.replace("제공된 기간 대안","4주 연장"));}
    // Reconstruct only to validate the Python sentence, never to invent a new recommendation.
    static String durationAdvice(JsonNode n){
        var cur=n.path("current");double probability=cur.path("goal_probability_pct").asDouble();
        var eligible=new ArrayList<JsonNode>();for(var row:n.path("options"))if(row.path("goal_probability_pct").asDouble()>=70)eligible.add(row);
        eligible.sort(java.util.Comparator.comparingInt(r->r.path("change_days").asInt()));
        String result="목표 "+String.format(java.util.Locale.ROOT,"%,d",n.path("goal").asLong())+"명: 현재 기간으로 달성 확률 "+cur.path("goal_probability_pct").asString()+"%";
        if(probability<70){var best=eligible.stream().findFirst();result+=best.isPresent()?" → "+best.get().path("end_date").asString()+"까지("+String.format(java.util.Locale.ROOT,"%+d",best.get().path("change_days").asInt())+"일) 운영하면 "+best.get().path("goal_probability_pct").asString()+"%":" → 제공된 기간 대안으로도 70%에 못 미침(목표 조정 또는 홍보 강화 검토)";}
        else if(!eligible.isEmpty()&&eligible.getFirst().path("change_days").asInt()<0){var best=eligible.getFirst();result+=" (참고: "+String.format(java.util.Locale.ROOT,"%+d",best.path("change_days").asInt())+"일 단축해도 "+best.path("goal_probability_pct").asString()+"%)";}
        return result;
    }
    /** v5.1 흥행 시나리오(참여 예측 × 배수): 정수 인원 0~10억, 배수 1~5 두 숫자만 공개. */
    private static void scenario(JsonNode r,ObjectNode x){
        numbers(r,x,"scenario_participants","scenario_multiplier");
        var p=r.get("scenario_participants");var m=r.get("scenario_multiplier").decimalValue();
        if(!p.isIntegralNumber()||p.asLong()<0||p.asLong()>1_000_000_000||m.compareTo(BigDecimal.ONE)<0||m.compareTo(new BigDecimal("5"))>0)bad();
    }
    private static void optionalProbability(JsonNode n,ObjectNode o){if(n.has("goal_probability_pct")){var v=n.get("goal_probability_pct");if(v.isNull()){o.putNull("goal_probability_pct");return;}number(v);if(v.doubleValue()<0||v.doubleValue()>100)bad();o.set("goal_probability_pct",v);}}
    private static void patternText(JsonNode n,ObjectNode o,String k,String pattern){String s=text(n,k);if(!s.matches(pattern))bad();o.put(k,s);}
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
    private static void withholdLow(ObjectNode blocks,ObjectNode availability,String key){if(blocks.remove(key)!=null)availability.put(key,PythonAiExtensions.WITHHELD_LOW_SAMPLE);}
    private static void bad(){throw new IllegalArgumentException("Unreviewed AI insight shape");}
}
