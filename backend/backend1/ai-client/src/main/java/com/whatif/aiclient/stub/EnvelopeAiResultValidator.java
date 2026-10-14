package com.whatif.aiclient.stub;

import com.whatif.aiclient.api.AiResultValidator;
import com.whatif.aiclient.api.ExpectedRun;
import com.whatif.aiclient.api.ResultCheck;
import com.whatif.aiclient.dto.AiDtos.JobResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 1차 구현: 봉투(ID·mode·기준일)·모델 버전·FALLBACK·scenario_runs 일치·Before null 일관성.
 * TODO(B1, 10/13): 주차·운영일(휴무일 제외)·합계·변화율·구간·REAL 규칙 등 check_contract.py의 나머지 규칙 이식 + fixture 11/17/25/26 단위 테스트.
 */
public final class EnvelopeAiResultValidator implements AiResultValidator {

    @Override
    @SuppressWarnings("unchecked")
    public ResultCheck check(ExpectedRun ex, JobResult r) {
        List<String> v = new ArrayList<>();
        eq(v, "ai_job_id", ex.aiJobId(), r.aiJobId());
        eq(v, "simulation_id", ex.simulationId(), r.simulationId());
        eq(v, "data_mode", ex.dataMode(), r.dataMode());
        eq(v, "forecast_origin", ex.forecastOrigin(), r.forecastOrigin());
        Map<String, Object> p = r.prediction();
        if (p == null) { v.add("prediction missing"); return new ResultCheck(v); }
        eq(v, "model_version", ex.modelVersion(), p.get("model_version"));
        eq(v, "data_snapshot_id", ex.dataSnapshotId(), p.get("data_snapshot_id"));
        Object exec = p.get("executed_model_version");
        if ("COMPLETED".equals(r.status())) {
            eq(v, "executed_model_version", ex.modelVersion(), exec);
            if (p.get("fallback_reason_code") != null) v.add("COMPLETED with fallback_reason_code");
        } else if ("FALLBACK".equals(r.status())) {
            if (Objects.equals(exec, ex.modelVersion()) || !ex.fallbackModelVersions().contains(exec)) v.add("FALLBACK model not allowed at I02: " + exec);
            if (p.get("fallback_reason_code") == null) v.add("FALLBACK without fallback_reason_code");
        } else v.add("unexpected status " + r.status());

        List<Map<String, Object>> weeks = (List<Map<String, Object>>) p.getOrDefault("weekly_predictions", List.of());
        List<Object> starts = weeks.stream().map(w -> ((Map<String, Object>) w.get("week")).get("start_date")).toList();
        List<Map<String, Object>> runs = (List<Map<String, Object>>) p.getOrDefault("scenario_runs", List.of());
        Map<String, Object> with = null, without = null;
        for (Map<String, Object> run : runs) {
            if ("WITH_PROGRAM".equals(run.get("scenario"))) with = run;
            if ("WITHOUT_PROGRAM".equals(run.get("scenario"))) without = run;
        }
        if (runs.size() != 2 || with == null || without == null) { v.add("scenario_runs must have WITH_PROGRAM and WITHOUT_PROGRAM"); return new ResultCheck(v); }
        String origin = ex.forecastOrigin().toString();
        runRef(v, "WITH_PROGRAM", with, exec, ex.dataSnapshotId(), origin, starts);
        if (!List.of().equals(with.get("excluded_feature_groups"))) v.add("WITH_PROGRAM must exclude nothing");
        if (!List.of("NEW_PROGRAM").equals(without.get("excluded_feature_groups"))) v.add("WITHOUT_PROGRAM must exclude NEW_PROGRAM");
        boolean allNull = weeks.stream().allMatch(w -> w.get("baseline") == null);
        if ("NOT_RUN".equals(without.get("run_status"))) {
            if (!allNull) v.add("NOT_RUN but baseline values present");
            for (Map<String, Object> w : weeks) {
                Map<String, Object> c = (Map<String, Object>) w.get("comparison");
                if (c.get("absolute_change") != null || c.get("percent_change") != null || !"BASELINE_UNAVAILABLE".equals(c.get("reason_code")))
                    v.add("Before null but comparison not null+BASELINE_UNAVAILABLE");
            }
        } else {
            runRef(v, "WITHOUT_PROGRAM", without, exec, ex.dataSnapshotId(), origin, starts);
            if (!Objects.equals(with.get("feature_set_version"), without.get("feature_set_version"))) v.add("feature_set_version differs");
            if (weeks.stream().anyMatch(w -> w.get("baseline") == null)) v.add("Before executed but week baseline null");
        }
        Map<String, Object> base = (Map<String, Object>) p.get("baseline");
        if (base == null || !"MODEL_WITHOUT_PROGRAM".equals(base.get("method")) || !Boolean.TRUE.equals(base.get("is_counterfactual")))
            v.add("baseline must be MODEL_WITHOUT_PROGRAM / is_counterfactual=true");
        return new ResultCheck(v);
    }

    private static void runRef(List<String> v, String name, Map<String, Object> run, Object model, String snap, String origin, List<Object> starts) {
        eq(v, name + ".model_version", model, run.get("model_version"));
        eq(v, name + ".data_snapshot_id", snap, run.get("data_snapshot_id"));
        eq(v, name + ".forecast_origin", origin, run.get("forecast_origin"));
        eq(v, name + ".target_week_start_dates", starts, run.get("target_week_start_dates"));
    }

    private static void eq(List<String> v, String f, Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) v.add(f + " mismatch: expected=" + expected + " actual=" + actual);
    }
}
