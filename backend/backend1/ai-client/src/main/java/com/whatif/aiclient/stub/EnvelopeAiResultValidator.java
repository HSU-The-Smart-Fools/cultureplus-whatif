package com.whatif.aiclient.stub;

import com.whatif.aiclient.api.AiResultValidator;
import com.whatif.aiclient.api.ExpectedRun;
import com.whatif.aiclient.api.ResultCheck;
import com.whatif.aiclient.dto.AiDtos.JobResult;
import com.whatif.common.DataMode;
import com.whatif.scenario.model.NormalizedScenario;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * I05 결과 검증. 기준 명세는 계약 패키지 tests/check_contract.py의 check_prediction(53~133행)이며
 * 주석의 R01~R54는 그 규칙 번호(PR 대응표), E1~E3은 봉투 규칙이다.
 * 구조 오류(누락·타입)는 예외 없이 "경로: 사유" violation으로 돌려준다(Tree).
 * check()의 catch는 마지막 안전망이다. 정상 동작에서는 걸리면 안 되며, 걸리면 SAFETY_NET 접두 violation으로 드러난다.
 * 클래스 이름·패키지는 B2 테스트가 import하므로 유지한다.
 */
public final class EnvelopeAiResultValidator implements AiResultValidator {
    /** 안전망 violation 접두. 테스트가 이 문자열이 없음을 단언한다. */
    public static final String SAFETY_NET = "prediction: 검증 중 예외 ";
    private final OfficialPredictionValidator official;

    /** Legacy/default wiring deliberately has no approved REAL bundle. */
    public EnvelopeAiResultValidator() { this(List.of()); }
    public EnvelopeAiResultValidator(List<com.whatif.aiclient.model.OfficialFacilityMapping.Support> supports) {
        this.official = new OfficialPredictionValidator(supports);
    }

    private static final BigDecimal TOL = new BigDecimal("0.01");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** Same official numeric/identity rules, without inventing a Job envelope. */
    public ResultCheck checkSynchronous(ExpectedRun expected,Map<String,Object> prediction) {
        var errors=new ArrayList<String>();
        try{official.checkSynchronous(expected,prediction,errors);}catch(RuntimeException e){errors.add(SAFETY_NET+e.getClass().getSimpleName());}
        return new ResultCheck(List.copyOf(errors));
    }

    @Override
    public ResultCheck check(ExpectedRun ex, JobResult r) {
        List<String> v = new ArrayList<>();
        try {
            if (r != null && com.whatif.aiclient.model.PredictionSemantics.official(r.prediction()))
                official.check(ex, r, v);
            else run(ex, r, v);
        } catch (RuntimeException e) {
            v.add(SAFETY_NET + e.getClass().getSimpleName());
        }
        return new ResultCheck(List.copyOf(v));
    }

    private static void run(ExpectedRun ex, JobResult r, List<String> v) {
        if (ex == null) { v.add("expected: 누락"); return; }
        if (r == null) { v.add("result: 누락"); return; }
        // E1·E2 봉투 (Py 153)
        eq(v, "ai_job_id", ex.aiJobId(), r.aiJobId());
        eq(v, "simulation_id", ex.simulationId(), r.simulationId());
        eq(v, "data_mode", ex.dataMode(), r.dataMode());
        eq(v, "forecast_origin", ex.forecastOrigin(), r.forecastOrigin());
        if (ex.scenario() == null) v.add("expected.scenario: 누락 (R11·R17을 검사할 수 없음)");
        Map<String, Object> p = r.prediction();
        if (p == null) { v.add("prediction: 누락"); return; }
        Tree t = new Tree(v);
        String exec = models(t, v, ex, r.status(), p);

        // R01
        List<Tree.Indexed> ws = t.objs(p, "weekly_predictions", "weekly_predictions");
        Map<String, Object> ps = t.obj(p, "period_summary", "period_summary");
        Map<String, Object> base = t.obj(p, "baseline", "baseline");
        if (ws == null) ws = List.of();
        String reqStart = t.str(ps, "requested_start_date", "period_summary.requested_start_date");
        String reqEnd = t.str(ps, "requested_end_date", "period_summary.requested_end_date");
        List<Week> weeks = weeks(t, ex.scenario(), ws, reqStart, reqEnd);
        List<String> starts = new ArrayList<>();
        for (Week w : weeks) starts.add(w.start);
        BigDecimal withTotal = period(t, ex.scenario(), weeks, ps, reqStart, reqEnd);
        Set<Object> codes = limitationCodes(t, p);

        Runs runs = runs(t, p, ex, exec, starts, weeks, base);
        BigDecimal total = baseline(t, weeks, ps, base);
        mode(t, ex.dataMode(), p, base, weeks, runs, total, codes);
        comparisons(t, p, weeks, withTotal, total);
        limitsAnalogs(t, p, codes);
    }

    /** R02~R05, E3. executed_model_version을 돌려준다(run 기준값). */
    private static String models(Tree t, List<String> v, ExpectedRun ex, String status, Map<String, Object> p) {
        eq(v, "model_version", ex.modelVersion(), t.raw(p, "model_version", "model_version"));              // R02
        eq(v, "data_snapshot_id", ex.dataSnapshotId(), t.raw(p, "data_snapshot_id", "data_snapshot_id"));  // R02
        String exec = t.str(p, "executed_model_version", "executed_model_version");
        Object reason = t.raw(p, "fallback_reason_code", "fallback_reason_code");
        List<String> fallbacks = ex.fallbackModelVersions() == null ? List.of() : ex.fallbackModelVersions();
        if ("COMPLETED".equals(status)) {
            eq(v, "executed_model_version", ex.modelVersion(), exec);                                      // R03
            if (reason != null) t.add("fallback_reason_code", "COMPLETED인데 값이 있음");                     // R03
        } else if ("FALLBACK".equals(status)) {
            if (exec != null && (exec.equals(ex.modelVersion()) || !fallbacks.contains(exec)))             // R04
                t.add("executed_model_version", "I02가 허용하지 않은 FALLBACK 모델 " + exec);
            if (!truthy(reason)) t.add("fallback_reason_code", "FALLBACK인데 값이 없음");                       // R05
        } else {
            t.add("status", "COMPLETED/FALLBACK이 아님 (" + status + ")");                                  // E3
        }
        return exec;
    }

    /** 주 하나에서 뒤 규칙이 쓰는 값. 없으면 null. */
    private record Week(String path, String start, String end, BigDecimal baseline, BigDecimal estimate,
                        Map<String, Object> comparison, String provenance) { }

    /** R06~R09, R14~R21 */
    private static List<Week> weeks(Tree t, NormalizedScenario sc, List<Tree.Indexed> ws, String reqStart, String reqEnd) {
        List<Week> out = new ArrayList<>();
        if (ws.isEmpty()) t.add("weekly_predictions", "비어 있음");                                          // R06
        for (Tree.Indexed iw : ws) {
            Map<String, Object> w = iw.node();
            String wp = iw.path();
            Map<String, Object> z = t.obj(w, "week", wp + ".week");
            String start = t.str(z, "start_date", wp + ".week.start_date");
            String end = t.str(z, "end_date", wp + ".week.end_date");
            LocalDate a = t.asDate(start, wp + ".week.start_date"), e = t.asDate(end, wp + ".week.end_date");
            if (a != null && e != null) {
                long d = ChronoUnit.DAYS.between(a, e);
                if (d < 0 || d > 6) t.add(wp + ".week", "start~end가 0~6일이 아님 (" + d + ")");                // R14
            }
            if (z != null) {
                String os = t.str(z, "overlap_start_date", wp + ".week.overlap_start_date");
                String oe = t.str(z, "overlap_end_date", wp + ".week.overlap_end_date");
                if (start != null && reqStart != null && os != null && !os.equals(max(start, reqStart)))   // R15
                    t.add(wp + ".week.overlap_start_date", "max(start_date, requested_start_date)=" + max(start, reqStart) + "이 아님 (" + os + ")");
                if (end != null && reqEnd != null && oe != null && !oe.equals(min(end, reqEnd)))             // R16
                    t.add(wp + ".week.overlap_end_date", "min(end_date, requested_end_date)=" + min(end, reqEnd) + "이 아님 (" + oe + ")");
                List<String> days = t.strs(z, "program_operating_days", wp + ".week.program_operating_days");
                LocalDate oa = t.asDate(os, wp + ".week.overlap_start_date"), ob = t.asDate(oe, wp + ".week.overlap_end_date");
                if (days != null && oa != null && ob != null && sc != null) {
                    List<String> want = operatingDays(oa, ob, sc.operatingSchedule());
                    if (!want.equals(days)) t.add(wp + ".week.program_operating_days", "기간∩요일−휴무일=" + want + "이 아님 (" + days + ")"); // R17
                }
                if (days != null && days.isEmpty()) t.add(wp + ".week.program_operating_days", "운영일 없는 주는 빼야 함"); // R18
            }
            BigDecimal b = t.numOrNull(w, "baseline", wp + ".baseline");
            Map<String, Object> i = t.obj(w, "with_program", wp + ".with_program");
            BigDecimal x = t.num(i, "estimate", wp + ".with_program.estimate");
            if (i != null) interval(t, i, x, wp + ".with_program");
            Map<String, Object> c = t.obj(w, "comparison", wp + ".comparison");
            String prov = t.str(w, "provenance", wp + ".provenance");
            out.add(new Week(wp, start, end, b, x, c, prov));
        }
        List<String> starts = new ArrayList<>();
        for (Week w : out) if (w.start != null) starts.add(w.start);
        if (new HashSet<>(starts).size() != starts.size()) t.add("weekly_predictions", "week.start_date 중복");  // R08
        List<String> sorted = new ArrayList<>(starts);
        sorted.sort(null);
        if (!sorted.equals(starts)) t.add("weekly_predictions", "week.start_date 오름차순이 아님");             // R09
        return out;
    }

    /** R19~R21 */
    private static void interval(Tree t, Map<String, Object> i, BigDecimal x, String path) {
        BigDecimal lo = t.numOrNull(i, "lower", path + ".lower"), up = t.numOrNull(i, "upper", path + ".upper");
        if ((lo == null) != (up == null)) t.add(path, "lower/upper 한쪽만 있음");                             // R19
        else if (lo == null) {
            if (!truthy(t.strOrNull(i, "interval_reason_code", path + ".interval_reason_code")))
                t.add(path + ".interval_reason_code", "구간 null인데 값이 없음");                               // R20
        } else if (x != null && !(lo.signum() >= 0 && lo.compareTo(x) <= 0 && x.compareTo(up) <= 0)) {
            t.add(path, "0≤lower≤estimate≤upper가 아님");                                                     // R21
        }
    }

    /** R07, R10~R13, R22, R23. with_program_total을 돌려준다. */
    private static BigDecimal period(Tree t, NormalizedScenario sc, List<Week> weeks, Map<String, Object> ps, String reqStart, String reqEnd) {
        if (ps == null) return null;
        BigDecimal count = t.num(ps, "week_count", "period_summary.week_count");
        if (count != null && count.compareTo(BigDecimal.valueOf(weeks.size())) != 0)
            t.add("period_summary.week_count", "주 개수 " + weeks.size() + "와 다름 (" + count.toPlainString() + ")"); // R07
        BigDecimal total = t.num(ps, "with_program_total", "period_summary.with_program_total");
        BigDecimal sum = BigDecimal.ZERO;
        boolean all = true;
        for (Week w : weeks) if (w.estimate == null) all = false; else sum = sum.add(w.estimate);
        if (total != null && all && sum.subtract(total).abs().compareTo(TOL) > 0)
            t.add("period_summary.with_program_total", "주 estimate 합 " + sum.toPlainString() + "과 다름");    // R10
        if (sc != null) {                                                                                  // R11 (누락은 run()에서 이미 보고)
            if (reqStart != null) eq(t, "period_summary.requested_start_date", str(sc.startDate()), reqStart);
            if (reqEnd != null) eq(t, "period_summary.requested_end_date", str(sc.endDate()), reqEnd);
        }
        if (!weeks.isEmpty()) {                                                                            // R12
            eq(t, "period_summary.aggregated_start_date", weeks.get(0).start, t.raw(ps, "aggregated_start_date", "period_summary.aggregated_start_date"));
            eq(t, "period_summary.aggregated_end_date", weeks.get(weeks.size() - 1).end, t.raw(ps, "aggregated_end_date", "period_summary.aggregated_end_date"));
        }
        eq(t, "period_summary.aggregation_note_code", "FULL_SOURCE_WEEKS_NOT_EXACT_EVENT_DAYS",
                t.raw(ps, "aggregation_note_code", "period_summary.aggregation_note_code"));               // R13
        BigDecimal lo = t.numOrNull(ps, "lower", "period_summary.lower"), up = t.numOrNull(ps, "upper", "period_summary.upper");
        if ((lo == null) != (up == null)) t.add("period_summary", "lower/upper 한쪽만 있음");                  // R22
        else if (lo == null && !truthy(t.strOrNull(ps, "interval_reason_code", "period_summary.interval_reason_code")))
            t.add("period_summary.interval_reason_code", "구간 null인데 값이 없음");                            // R23
        return total;
    }

    private record Runs(Map<String, Object> with, Map<String, Object> without, String withoutStatus, String withoutPath) { }

    /** R24~R33. WITHOUT_PROGRAM run을 못 찾으면 null. */
    private static Runs runs(Tree t, Map<String, Object> p, ExpectedRun ex, String exec, List<String> starts,
                             List<Week> weeks, Map<String, Object> base) {
        List<Tree.Indexed> rs = t.objs(p, "scenario_runs", "scenario_runs");
        if (rs == null) return null;
        Tree.Indexed with = null, without = null;
        List<Object> names = new ArrayList<>();
        int nWith = 0, nWithout = 0;
        for (Tree.Indexed run : rs) {
            String s = t.str(run.node(), "scenario", run.path() + ".scenario");
            names.add(s);
            if ("WITH_PROGRAM".equals(s)) { with = run; nWith++; }
            else if ("WITHOUT_PROGRAM".equals(s)) { without = run; nWithout++; }
        }
        if (rs.size() != 2 || nWith != 1 || nWithout != 1) {                                                 // R24
            t.add("scenario_runs", "WITH_PROGRAM·WITHOUT_PROGRAM 각 1개여야 함 (" + names + ")");
            return null;
        }
        String origin = ex.forecastOrigin() == null ? null : ex.forecastOrigin().toString();
        Map<String, Object> wp = with.node(), wo = without.node();
        eq(t, with.path() + ".run_status", "EXECUTED", t.raw(wp, "run_status", with.path() + ".run_status"));                    // R25
        eq(t, with.path() + ".excluded_feature_groups", List.of(), t.raw(wp, "excluded_feature_groups", with.path() + ".excluded_feature_groups"));
        ref(t, with.path(), wp, exec, ex.dataSnapshotId(), origin, starts);                                                       // R26
        eq(t, without.path() + ".excluded_feature_groups", List.of("NEW_PROGRAM"),
                t.raw(wo, "excluded_feature_groups", without.path() + ".excluded_feature_groups"));                               // R27
        String st = t.str(wo, "run_status", without.path() + ".run_status");
        if ("NOT_RUN".equals(st)) {
            if (!truthy(t.raw(wo, "reason_code", without.path() + ".reason_code"))) t.add(without.path() + ".reason_code", "NOT_RUN인데 값이 없음"); // R28
            if (t.raw(wo, "model_version", without.path() + ".model_version") != null) t.add(without.path() + ".model_version", "NOT_RUN인데 값이 있음");
            eq(t, without.path() + ".target_week_start_dates", List.of(), t.raw(wo, "target_week_start_dates", without.path() + ".target_week_start_dates"));
            for (Week w : weeks) if (w.baseline != null) t.add(w.path + ".baseline", "NOT_RUN인데 값이 있음");       // R29
            if (base != null) {                                                                                                   // R30
                Map<String, Object> want = new HashMap<>();
                want.put("metric", "baseline");
                want.put("reason_code", base.get("reason_code"));
                List<Object> um = t.arr(p, "unavailable_metrics", "unavailable_metrics");
                if (um != null && !um.contains(want)) t.add("unavailable_metrics", "{metric: baseline, reason_code: baseline.reason_code} 없음");
            }
        } else {
            ref(t, without.path(), wo, exec, ex.dataSnapshotId(), origin, starts);                                                // R31
            eq(t, without.path() + ".feature_set_version", t.raw(wp, "feature_set_version", with.path() + ".feature_set_version"),
                    t.raw(wo, "feature_set_version", without.path() + ".feature_set_version"));                                   // R32
            for (Week w : weeks) if (w.baseline == null) t.add(w.path + ".baseline", "Before 실행됨인데 null");                    // R33
        }
        return new Runs(wp, wo, st, without.path());
    }

    private static void ref(Tree t, String path, Map<String, Object> run, String model, String snap, String origin, List<String> starts) {
        eq(t, path + ".model_version", model, t.raw(run, "model_version", path + ".model_version"));
        eq(t, path + ".data_snapshot_id", snap, t.raw(run, "data_snapshot_id", path + ".data_snapshot_id"));
        eq(t, path + ".forecast_origin", origin, t.raw(run, "forecast_origin", path + ".forecast_origin"));
        eq(t, path + ".target_week_start_dates", starts, t.raw(run, "target_week_start_dates", path + ".target_week_start_dates"));
    }

    /** R34~R37. Before 합계(주 baseline이 모두 있을 때만, 아니면 null)를 돌려준다. */
    private static BigDecimal baseline(Tree t, List<Week> weeks, Map<String, Object> ps, Map<String, Object> base) {
        BigDecimal total = BigDecimal.ZERO;
        for (Week w : weeks) { if (w.baseline == null) { total = null; break; } total = total.add(w.baseline); }
        if (weeks.isEmpty()) total = BigDecimal.ZERO;
        if (base == null) return total;
        eq(t, "baseline.method", "MODEL_WITHOUT_PROGRAM", t.raw(base, "method", "baseline.method"));                              // R34
        if (!Boolean.TRUE.equals(t.raw(base, "is_counterfactual", "baseline.is_counterfactual"))) t.add("baseline.is_counterfactual", "true가 아님");
        eq(t, "baseline.counterfactual_basis", "MODEL_CONDITIONAL", t.raw(base, "counterfactual_basis", "baseline.counterfactual_basis")); // R35
        eq(t, "baseline.selection_rule", "EXCLUDE_NEW_PROGRAM", t.raw(base, "selection_rule", "baseline.selection_rule"));
        BigDecimal pt = t.numOrNull(base, "period_total", "baseline.period_total");                                               // R36
        if (!numEq(total, pt)) t.add("baseline.period_total", "주 baseline 합 " + plain(total) + "과 다름 (" + plain(pt) + ")");
        if (ps != null) {
            BigDecimal bt = t.numOrNull(ps, "baseline_total", "period_summary.baseline_total");
            if (!numEq(total, bt)) t.add("period_summary.baseline_total", "주 baseline 합 " + plain(total) + "과 다름 (" + plain(bt) + ")");
        }
        if (total == null && !truthy(t.raw(base, "reason_code", "baseline.reason_code"))) t.add("baseline.reason_code", "Before 합계 null인데 값이 없음"); // R37
        return total;
    }

    /** R38~R46 */
    private static void mode(Tree t, DataMode mode, Map<String, Object> p, Map<String, Object> base, List<Week> weeks, Runs runs,
                             BigDecimal total, Set<Object> codes) {
        Map<String, Object> td = t.obj(p, "target_definition", "target_definition");
        Object pet = t.raw(td, "point_estimate_type", "target_definition.point_estimate_type");
        boolean newProgramApplied = false;
        List<Tree.Indexed> af = t.objs(p, "applied_features", "applied_features");
        if (af != null) for (Tree.Indexed f : af) if ("NEW_PROGRAM".equals(t.raw(f.node(), "feature_group", f.path() + ".feature_group"))) newProgramApplied = true;
        Object prov = t.raw(base, "provenance", "baseline.provenance");
        Object vs = t.raw(base, "validation_status", "baseline.validation_status");
        if (mode == DataMode.MOCK) {
            if (base != null) {                                                                            // R38
                eq(t, "baseline.provenance", "MOCK", prov);
                if (!"NOT_EVALUATED".equals(vs) && !"NOT_VALIDATED".equals(vs)) t.add("baseline.validation_status", "MOCK은 NOT_EVALUATED/NOT_VALIDATED만 (" + vs + ")");
            }
            if (td != null) eq(t, "target_definition.point_estimate_type", "MOCK_FIXED", pet);          // R39
            if (t.raw(p, "validation_metrics", "validation_metrics") != null) t.add("validation_metrics", "MOCK인데 값이 있음"); // R40
            if (!codes.contains("MOCK_ONLY")) t.add("limitations", "MOCK_ONLY 없음");      // R41
        } else {
            if (base != null) eq(t, "baseline.provenance", "MODEL", prov);                                 // R42
            for (Week w : weeks) if ("MOCK".equals(w.provenance)) t.add(w.path + ".provenance", "REAL인데 MOCK");
            if (td != null && "MOCK_FIXED".equals(pet)) t.add("target_definition.point_estimate_type", "REAL인데 MOCK_FIXED"); // R43
            if (base != null && total != null && !"VALIDATED".equals(vs)) t.add("baseline.validation_status", "REAL Before가 VALIDATED가 아님 (" + vs + ")"); // R44
            if (!newProgramApplied && runs != null) {                                                      // R45
                if (!"REUSED_WITH_PROGRAM".equals(runs.withoutStatus) || !"PROGRAM_FEATURES_NOT_APPLIED".equals(runs.without.get("reason_code")))
                    t.add(runs.withoutPath, "NEW_PROGRAM 특징 미적용이면 REUSED_WITH_PROGRAM + PROGRAM_FEATURES_NOT_APPLIED여야 함");
            }
        }
        if (runs != null && "REUSED_WITH_PROGRAM".equals(runs.withoutStatus)) {                           // R46
            for (Week w : weeks) if (!numEq(w.baseline, w.estimate)) t.add(w.path + ".baseline", "REUSED_WITH_PROGRAM인데 estimate와 다름");
        }
    }

    /** R47~R51 (주별 + 기간) */
    private static void comparisons(Tree t, Map<String, Object> p, List<Week> weeks, BigDecimal withTotal, BigDecimal total) {
        for (Week w : weeks) comparison(t, w.path + ".comparison", w.baseline, w.estimate, w.comparison);
        comparison(t, "comparison", total, withTotal, t.obj(p, "comparison", "comparison"));
    }

    private static void comparison(Tree t, String path, BigDecimal b, BigDecimal x, Map<String, Object> c) {
        if (c == null) return;
        eq(t, path + ".comparison_type", "MODEL_SCENARIO_DIFFERENCE", t.raw(c, "comparison_type", path + ".comparison_type")); // R47
        if (!Boolean.FALSE.equals(t.raw(c, "is_causal_effect", path + ".is_causal_effect"))) t.add(path + ".is_causal_effect", "false가 아님");
        BigDecimal abs = t.numOrNull(c, "absolute_change", path + ".absolute_change");
        BigDecimal pct = t.numOrNull(c, "percent_change", path + ".percent_change");
        Object reason = t.raw(c, "reason_code", path + ".reason_code");
        if (b == null) {                                                                                   // R48
            if (abs != null || pct != null || !"BASELINE_UNAVAILABLE".equals(reason))
                t.add(path, "Before null이면 absolute/percent_change null + BASELINE_UNAVAILABLE");
            return;
        }
        if (abs == null) t.add(path + ".absolute_change", "Before가 있는데 null");
        else if (x != null && abs.subtract(x.subtract(b)).abs().compareTo(TOL) > 0)
            t.add(path + ".absolute_change", "estimate−baseline=" + x.subtract(b).toPlainString() + "과 다름 (" + abs.toPlainString() + ")"); // R49
        if (b.signum() == 0) {                                                                             // R50
            if (pct != null || !"ZERO_BASELINE".equals(reason)) t.add(path, "Before 0이면 percent_change null + ZERO_BASELINE");
        } else if (x != null) {                                                                            // R51
            BigDecimal want = x.subtract(b).divide(b, MathContext.DECIMAL128).multiply(HUNDRED).setScale(2, RoundingMode.HALF_UP);
            if (pct == null) t.add(path + ".percent_change", "Before가 0이 아닌데 null");
            else if (pct.subtract(want).abs().compareTo(TOL) > 0) t.add(path + ".percent_change", want.toPlainString() + "과 다름 (" + pct.toPlainString() + ")");
        }
    }

    /** R52~R54 */
    private static void limitsAnalogs(Tree t, Map<String, Object> p, Set<Object> codes) {
        for (String need : List.of("NOT_CAUSAL", "MODEL_CONDITIONAL_DIFFERENCE"))
            if (!codes.contains(need)) t.add("limitations", need + " 없음");                                // R52
        List<Tree.Indexed> an = t.objs(p, "historical_analogs", "historical_analogs");
        Map<String, Object> dq = t.obj(p, "data_quality", "data_quality");
        BigDecimal count = t.num(dq, "analog_count", "data_quality.analog_count");
        if (an != null && count != null && count.compareTo(BigDecimal.valueOf(an.size())) < 0)
            t.add("data_quality.analog_count", "historical_analogs " + an.size() + "개보다 작음");           // R53
        if (an != null) {
            Set<Object> ids = new HashSet<>();
            for (Tree.Indexed a : an) if (!ids.add(t.raw(a.node(), "event_id", a.path() + ".event_id")))
                t.add(a.path() + ".event_id", "중복");                                                       // R54
        }
    }

    /** limitations[].code 집합(R41·R52가 함께 쓴다). */
    private static Set<Object> limitationCodes(Tree t, Map<String, Object> p) {
        Set<Object> codes = new HashSet<>();
        List<Tree.Indexed> ls = t.objs(p, "limitations", "limitations");
        if (ls != null) for (Tree.Indexed l : ls) codes.add(t.raw(l.node(), "code", l.path() + ".code"));
        return codes;
    }

    /** Py operating_days: 기간 ∩ 운영 요일 − closed_dates */
    static List<String> operatingDays(LocalDate a, LocalDate e, NormalizedScenario.Schedule s) {
        List<String> out = new ArrayList<>();
        if (s == null || s.daysOfWeek() == null) return out;
        Set<LocalDate> closed = s.closedDates() == null ? Set.of() : new HashSet<>(s.closedDates());
        for (LocalDate d = a; !d.isAfter(e); d = d.plusDays(1))
            if (s.daysOfWeek().contains(d.getDayOfWeek()) && !closed.contains(d)) out.add(d.toString());
        return out;
    }

    private static boolean truthy(Object o) { return o != null && !(o instanceof String s && s.isEmpty()) && !Boolean.FALSE.equals(o); }
    private static boolean numEq(BigDecimal a, BigDecimal b) { return a == null ? b == null : b != null && a.compareTo(b) == 0; }
    private static String plain(BigDecimal d) { return d == null ? "null" : d.toPlainString(); }
    private static String str(Object o) { return o == null ? null : o.toString(); }
    private static String max(String a, String b) { return a.compareTo(b) >= 0 ? a : b; }
    private static String min(String a, String b) { return a.compareTo(b) <= 0 ? a : b; }

    private static void eq(List<String> v, String path, Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) v.add(path + ": expected=" + expected + " actual=" + actual);
    }

    private static void eq(Tree t, String path, Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) t.add(path, "expected=" + expected + " actual=" + actual);
    }
}
