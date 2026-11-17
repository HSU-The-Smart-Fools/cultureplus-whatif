package com.whatif.aiclient.stub;

import com.whatif.aiclient.api.ExpectedRun;
import com.whatif.aiclient.dto.AiDtos.JobResult;
import com.whatif.aiclient.http.OpenApiResponseValidator;
import com.whatif.aiclient.model.OfficialFacilityMapping.Support;
import com.whatif.aiclient.model.PredictionSemantics;
import com.whatif.common.DataMode;
import com.whatif.scenario.model.NormalizedScenario;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** BAI-1.1 official attendance validation. Never repairs or generates model numbers. */
final class OfficialPredictionValidator {
    private static final OpenApiResponseValidator SCHEMA = OpenApiResponseValidator.bai11();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final List<Support> supports;

    OfficialPredictionValidator(List<Support> supports) {
        this.supports = List.copyOf(supports);
        Set<String> keys = new HashSet<>();
        for (Support s : supports)
            if (!keys.add(s.facilityId() + "/" + s.snapshotId() + "/" + s.modelVersion()))
                throw new IllegalArgumentException("Duplicate approved facility bundle");
    }

    void check(ExpectedRun ex, JobResult result, List<String> errors) {
        eq(errors, "ai_job_id", ex.aiJobId(), result.aiJobId());
        eq(errors, "simulation_id", ex.simulationId(), result.simulationId());
        eq(errors, "forecast_origin", ex.forecastOrigin(), result.forecastOrigin());
        eq(errors, "data_mode", DataMode.REAL, result.dataMode());
        eq(errors, "status", "COMPLETED", result.status());
        checkSynchronous(ex,result.prediction(),errors);
    }

    void checkSynchronous(ExpectedRun ex, Map<String,Object> prediction, List<String> errors) {
        if (ex == null || ex.scenario() == null || ex.forecastOrigin() == null) {
            errors.add("expected: missing official scenario/origin");
            return;
        }
        if (nonFinite(prediction)) { errors.add("prediction: nonfinite number"); return; }
        List<String> shape = SCHEMA.validate("PredictionPayload", JSON.valueToTree(prediction));
        if (!shape.isEmpty()) { errors.addAll(shape); return; }
        eq(errors, "expected.data_mode", DataMode.REAL, ex.dataMode());
        Map<String, Object> p = prediction;
        eq(errors, "model_version", ex.modelVersion(), p.get("model_version"));
        eq(errors, "executed_model_version", ex.modelVersion(), p.get("executed_model_version"));
        eq(errors, "data_snapshot_id", ex.dataSnapshotId(), p.get("data_snapshot_id"));
        eq(errors, "fallback_reason_code", null, p.get("fallback_reason_code"));
        NormalizedScenario sc = ex.scenario();
        Support support = supports.stream().filter(s -> s.facilityId().equals(sc.facilityId())
                && s.snapshotId().equals(ex.dataSnapshotId()) && s.modelVersion().equals(ex.modelVersion()))
                .findFirst().orElse(null);
        if (support == null) { errors.add("facility_id: no approved facility/snapshot/model metadata"); return; }
        if (sc.startDate() == null || sc.endDate() == null || sc.operatingSchedule() == null
                || sc.operatingSchedule().daysOfWeek() == null || sc.operatingSchedule().closedDates() == null) {
            errors.add("scenario: missing dates/schedule"); return;
        }
        long length = ChronoUnit.DAYS.between(sc.startDate(), sc.endDate()) + 1;
        if (length < 7 || length > 182 || sc.startDate().isBefore(support.firstDate())
                || sc.endDate().isAfter(support.lastDate()) || sc.endDate().isAfter(LocalDate.of(2028, 12, 31))
                || !sc.startDate().isAfter(ex.forecastOrigin())) {
            errors.add("scenario: outside approved date range"); return;
        }
        eq(errors, "event_type", NormalizedScenario.EventType.EXHIBITION, sc.eventType());
        eq(errors, "confirmed_attributes", List.of(), sc.confirmedAttributes());
        Map<String, Object> td = obj(p.get("target_definition"));
        eq(errors, "target_definition.target", PredictionSemantics.OFFICIAL, td.get("target"));
        eq(errors, "target_definition.unit", "PERSONS", td.get("unit"));
        eq(errors, "target_definition.is_unique_persons", null, td.get("is_unique_persons"));
        eq(errors, "target_definition.aggregation_unit", PredictionSemantics.WINDOWS, td.get("aggregation_unit"));
        eq(errors, "target_definition.period_aggregation", "SUM_OF_WEEKLY_METRICS", td.get("period_aggregation"));
        eq(errors, "target_definition.point_estimate_type", "UNSPECIFIED", td.get("point_estimate_type"));

        List<String> operating = support.operatingDays(sc.startDate(), sc.endDate(), sc.operatingSchedule());
        if (operating.isEmpty()) errors.add("program_operating_days: no operating days");
        List<Map<String, Object>> ws = objects(p.get("weekly_predictions"));
        List<String> starts = new ArrayList<>();
        BigDecimal before = BigDecimal.ZERO, after = BigDecimal.ZERO;
        int i = 0, index = 1;
        for (LocalDate start = sc.startDate(); !start.isAfter(sc.endDate()); start = start.plusDays(7), index++) {
            LocalDate end = start.plusDays(6).isAfter(sc.endDate()) ? sc.endDate() : start.plusDays(6);
            List<String> days = support.operatingDays(start, end, sc.operatingSchedule());
            if (days.isEmpty()) continue;
            if (i >= ws.size()) { errors.add("weekly_predictions: missing operating window"); break; }
            Map<String, Object> w = ws.get(i++), week = obj(w.get("week"));
            eq(errors, "week.window_index", BigDecimal.valueOf(index), number(week.get("window_index")));
            for (String key : List.of("year", "month", "week_of_month")) eq(errors, "week." + key, null, week.get(key));
            for (String key : List.of("start_date", "overlap_start_date")) eq(errors, "week." + key, start.toString(), week.get(key));
            for (String key : List.of("end_date", "overlap_end_date")) eq(errors, "week." + key, end.toString(), week.get(key));
            eq(errors, "week.program_operating_days", days, week.get("program_operating_days"));
            starts.add(start.toString());
            BigDecimal b = number(w.get("baseline"));
            Map<String, Object> with = obj(w.get("with_program"));
            BigDecimal a = number(with.get("estimate"));
            if (b == null) { errors.add("baseline: official Before must be present"); b = BigDecimal.ZERO; }
            cents(errors, "baseline", b); cents(errors, "estimate", a);
            before = before.add(b); after = after.add(a);
            eq(errors, "weekly.provenance", "MODEL", w.get("provenance"));
            eq(errors, "weekly.lower", null, with.get("lower")); eq(errors, "weekly.upper", null, with.get("upper"));
            eq(errors, "weekly.interval_reason_code", "WEEKLY_INTERVAL_UNAVAILABLE", with.get("interval_reason_code"));
            comparison(errors, obj(w.get("comparison")), b, a);
        }
        if (i != ws.size()) errors.add("weekly_predictions: extra/duplicate/nonoperating windows");
        Map<String, Object> ps = obj(p.get("period_summary")), baseline = obj(p.get("baseline"));
        equalNumber(errors, "period_summary.baseline_total", before, ps.get("baseline_total"));
        equalNumber(errors, "period_summary.with_program_total", after, ps.get("with_program_total"));
        equalNumber(errors, "baseline.period_total", before, baseline.get("period_total"));
        equalNumber(errors, "period_summary.week_count", BigDecimal.valueOf(ws.size()), ps.get("week_count"));
        eq(errors, "period_summary.requested_start_date", sc.startDate().toString(), ps.get("requested_start_date"));
        eq(errors, "period_summary.requested_end_date", sc.endDate().toString(), ps.get("requested_end_date"));
        if (!operating.isEmpty()) {
            eq(errors, "period_summary.aggregated_start_date", operating.getFirst(), ps.get("aggregated_start_date"));
            eq(errors, "period_summary.aggregated_end_date", operating.getLast(), ps.get("aggregated_end_date"));
        }
        eq(errors, "period_summary.aggregation_note_code", "REQUEST_OPERATING_DAYS_ONLY", ps.get("aggregation_note_code"));
        interval(errors, ps, after, support.periodIntervalValidated());
        eq(errors, "baseline.method", "BASELINE_FORECAST_X_EFFECT_RATIO", baseline.get("method"));
        eq(errors, "baseline.validation_status", "REFERENCE_ONLY", baseline.get("validation_status"));
        eq(errors, "baseline.reason_code", "MODEL_VALIDATION_NOT_INDEPENDENTLY_VERIFIED", baseline.get("reason_code"));
        eq(errors, "baseline.is_counterfactual", true, baseline.get("is_counterfactual"));
        eq(errors, "baseline.counterfactual_basis", "MODEL_CONDITIONAL", baseline.get("counterfactual_basis"));
        eq(errors, "baseline.selection_rule", "EXCLUDE_NEW_PROGRAM", baseline.get("selection_rule"));
        eq(errors, "baseline.provenance", "MODEL", baseline.get("provenance"));
        comparison(errors, obj(p.get("comparison")), before, after);
        Set<Object> runNames = new HashSet<>(); String features = null;
        for (Map<String, Object> run : objects(p.get("scenario_runs"))) {
            if (!runNames.add(run.get("scenario"))) errors.add("scenario_runs: duplicate scenario");
            eq(errors, "scenario_runs.run_status", "EXECUTED", run.get("run_status"));
            eq(errors, "scenario_runs.model_version", ex.modelVersion(), run.get("model_version"));
            eq(errors, "scenario_runs.data_snapshot_id", ex.dataSnapshotId(), run.get("data_snapshot_id"));
            eq(errors, "scenario_runs.forecast_origin", ex.forecastOrigin().toString(), run.get("forecast_origin"));
            eq(errors, "scenario_runs.target_week_start_dates", starts, run.get("target_week_start_dates"));
            eq(errors, "scenario_runs.excluded_feature_groups", "WITHOUT_PROGRAM".equals(run.get("scenario"))
                    ? List.of("NEW_PROGRAM") : List.of(), run.get("excluded_feature_groups"));
            Object f = run.get("feature_set_version");
            if (!(f instanceof String text) || text.isBlank()) errors.add("scenario_runs: feature_set_version missing");
            else if (features == null) features = text; else eq(errors, "feature_set_version", features, text);
        }
        eq(errors, "scenario_runs", Set.of("WITH_PROGRAM", "WITHOUT_PROGRAM"), runNames);
        for (String key : List.of("audience", "dwell", "validation_metrics")) eq(errors, key, null, p.get(key));
        eq(errors, "historical_analogs", List.of(), p.get("historical_analogs"));
        equalNumber(errors, "analog_count", BigDecimal.ZERO, obj(p.get("data_quality")).get("analog_count"));
        Set<Object> codes = new HashSet<>();
        for (Map<String, Object> issue : objects(p.get("limitations"))) codes.add(issue.get("code"));
        for (String code : List.of("NOT_CAUSAL", "MODEL_CONDITIONAL_DIFFERENCE",
                "MODEL_VALIDATION_NOT_INDEPENDENTLY_VERIFIED", "DAILY_GRAIN_ONLY"))
            if (!codes.contains(code)) errors.add("limitations: missing " + code);
        boolean program = objects(p.get("applied_features")).stream().anyMatch(f -> "NEW_PROGRAM".equals(f.get("feature_group")));
        if (!program) errors.add("applied_features: NEW_PROGRAM missing");
        inputs(errors, objects(p.get("input_application")), sc);
        List<Map<String, Object>> cutoffs = objects(p.get("source_cutoffs"));
        if (cutoffs.isEmpty()) errors.add("source_cutoffs: missing provenance");
        for (Map<String, Object> cutoff : cutoffs) {
            eq(errors, "source_cutoffs.snapshot_id", ex.dataSnapshotId(), cutoff.get("snapshot_id"));
            if (cutoff.get("observed_through") instanceof String date && LocalDate.parse(date).isAfter(ex.forecastOrigin()))
                errors.add("source_cutoffs: observed after forecast_origin");
            if (cutoff.get("available_at") instanceof String date && OffsetDateTime.parse(date).toLocalDate().isAfter(ex.forecastOrigin()))
                errors.add("source_cutoffs: available after forecast_origin");
            if (cutoff.get("observed_through") == null || cutoff.get("available_at") == null) {
                eq(errors, "source_cutoffs.reason_code", "AS_OF_NOT_VERIFIED", cutoff.get("reason_code"));
                if (!codes.contains("AS_OF_NOT_VERIFIED")) errors.add("limitations: AS_OF_NOT_VERIFIED missing");
            }
        }
    }

    private static void inputs(List<String> errors, List<Map<String, Object>> inputs, NormalizedScenario sc) {
        Set<String> found = new HashSet<>();
        for (Map<String, Object> input : inputs) {
            String field = (String) input.get("field");
            if (!found.add(field)) errors.add("input_application: duplicate field");
            String want = switch (field) {
                case "facility_id", "start_date", "end_date", "event_type" -> "APPLIED";
                case "operating_schedule" -> "PARTIALLY_APPLIED";
                case "confirmed_attributes" -> "NOT_APPLICABLE";
                default -> "STORED";
            };
            eq(errors, "input_application." + field, want, input.get("status"));
            if ("operating_schedule".equals(field)) eq(errors, "operating_schedule.reason_code", "DAILY_GRAIN_ONLY", input.get("reason_code"));
            if (!"APPLIED".equals(want) && (!(input.get("reason_code") instanceof String reason) || reason.isBlank()))
                errors.add("input_application: omitted input needs reason");
        }
        if (!found.containsAll(List.of("facility_id", "start_date", "end_date", "event_type", "operating_schedule", "program_name", "description")))
            errors.add("input_application: required disclosure missing");
        if ((sc.fee() != null && !found.contains("fee")) || (sc.targetAudience() != null && !found.contains("target_audience"))
                || (sc.indoorOutdoor() != null && !found.contains("indoor_outdoor")))
            errors.add("input_application: optional supplied input disclosure missing");
    }

    private static void interval(List<String> errors, Map<String, Object> interval, BigDecimal point, boolean approved) {
        BigDecimal lo = number(interval.get("lower")), hi = number(interval.get("upper"));
        if ((lo == null) != (hi == null)) errors.add("period interval: one bound missing");
        if (lo != null && (!approved || lo.compareTo(point) > 0 || hi.compareTo(point) < 0))
            errors.add("period interval: unapproved or invalid bounds");
        if (lo == null && (!(interval.get("interval_reason_code") instanceof String reason) || reason.isBlank()))
            errors.add("period interval: missing unavailable reason");
    }
    private static void comparison(List<String> errors, Map<String, Object> c, BigDecimal b, BigDecimal a) {
        eq(errors, "comparison.is_causal_effect", false, c.get("is_causal_effect"));
        eq(errors, "comparison.comparison_type", "MODEL_SCENARIO_DIFFERENCE", c.get("comparison_type"));
        equalNumber(errors, "comparison.absolute_change", a.subtract(b), c.get("absolute_change"));
        if (b.signum() == 0) {
            eq(errors, "comparison.percent_change", null, c.get("percent_change"));
            eq(errors, "comparison.reason_code", "ZERO_BASELINE", c.get("reason_code"));
        } else {
            BigDecimal want = a.subtract(b).multiply(BigDecimal.valueOf(100)).divide(b, 2, RoundingMode.HALF_UP);
            equalNumber(errors, "comparison.percent_change", want, c.get("percent_change"));
        }
    }
    private static void cents(List<String> errors, String field, BigDecimal value) {
        if (value.stripTrailingZeros().scale() > 2) errors.add(field + ": more than two decimal places");
    }
    private static boolean nonFinite(Object value) {
        if (value instanceof Double d) return !Double.isFinite(d);
        if (value instanceof Float f) return !Float.isFinite(f);
        if (value instanceof Map<?, ?> map) return map.values().stream().anyMatch(OfficialPredictionValidator::nonFinite);
        if (value instanceof List<?> list) return list.stream().anyMatch(OfficialPredictionValidator::nonFinite);
        return false;
    }
    private static void equalNumber(List<String> errors, String field, BigDecimal expected, Object actual) {
        BigDecimal value = number(actual);
        if (value == null || value.compareTo(expected) != 0) errors.add(field + ": aggregate mismatch");
    }
    private static void eq(List<String> errors, String field, Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) errors.add(field + ": mismatch");
    }
    private static BigDecimal number(Object value) { return value == null ? null : new BigDecimal(value.toString()); }
    @SuppressWarnings("unchecked") private static Map<String, Object> obj(Object value) { return (Map<String, Object>) value; }
    @SuppressWarnings("unchecked") private static List<Map<String, Object>> objects(Object value) { return (List<Map<String, Object>>) value; }
}
