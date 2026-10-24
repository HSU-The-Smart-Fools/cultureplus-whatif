package com.whatif.aiclient.stub;

import com.whatif.aiclient.api.ExpectedRun;
import com.whatif.aiclient.api.ResultCheck;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.common.DataMode;
import com.whatif.scenario.model.NormalizedScenario;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EnvelopeAiResultValidator ↔ check_contract.py check_prediction. 테스트 이름은 PR 대응표의 "테스트" 열과 같다.
 * 모든 단언은 안전망(SAFETY_NET) violation이 없음을 함께 확인한다(알려진 입력에서 예외가 나면 버그다).
 */
@SuppressWarnings("unchecked")
class EnvelopeAiResultValidatorTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final LocalDate ORIGIN = LocalDate.parse("2026-10-14");
    static final ExpectedRun EX = AiClientSelfCheckTest.EXPECTED;
    static final ExpectedRun EX_REAL = new ExpectedRun(EX.simulationId(), EX.aiJobId(), ORIGIN, DataMode.REAL, EX.modelVersion(),
            EX.dataSnapshotId(), EX.fallbackModelVersions(), EX.scenario());
    /** Public 결과(11·25)에만 있는 봉투 키. 지우면 AI prediction과 같다(Py 158). */
    static final List<String> PUBLIC_ENVELOPE = List.of("simulation_id", "contract_version", "status", "data_mode", "forecast_origin", "plan");
    final EnvelopeAiResultValidator rv = new EnvelopeAiResultValidator();

    @SuppressWarnings("unchecked")
    static Map<String, Object> read(String file) {
        return JSON.readValue(Path.of(System.getProperty("contract.examples"), file).toFile(), Map.class);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> ai(String file) { return (Map<String, Object>) read(file).get("prediction"); }

    static Map<String, Object> pub(String file) {
        Map<String, Object> m = read(file);
        PUBLIC_ENVELOPE.forEach(m::remove);
        return m;
    }

    static Map<String, Object> p17() { return ai("17_internal_job_result.json"); }
    static Map<String, Object> p25() { return pub("25_result_before_unavailable.json"); }

    // ---------- 트리 조작
    @SuppressWarnings("unchecked") static Map<String, Object> o(Object x) { return (Map<String, Object>) x; }
    @SuppressWarnings("unchecked") static List<Object> l(Object x) { return (List<Object>) x; }
    static Map<String, Object> week(Map<String, Object> p, int i) { return o(l(p.get("weekly_predictions")).get(i)); }
    static Map<String, Object> run(Map<String, Object> p, int i) { return o(l(p.get("scenario_runs")).get(i)); }
    static Map<String, Object> obj(Map<String, Object> p, String k) { return o(p.get(k)); }

    /** Py realize(): MOCK 결과를 REAL 형태로(테스트 전용). */
    static Map<String, Object> realize(Map<String, Object> p) {
        obj(p, "baseline").put("provenance", "MODEL");
        obj(p, "baseline").put("validation_status", "VALIDATED");
        obj(p, "baseline").put("reason_code", null);
        obj(p, "target_definition").put("point_estimate_type", "MEAN");
        for (Object w : l(p.get("weekly_predictions"))) o(w).put("provenance", "MODEL");
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("name", "open_days_week"); f.put("purpose", "PREDICTION"); f.put("provenance", "MODEL"); f.put("feature_group", "NEW_PROGRAM");
        p.put("applied_features", new ArrayList<>(List.of(f)));
        return p;
    }

    static void noProgram(Map<String, Object> p) { o(l(p.get("applied_features")).get(0)).put("feature_group", "FACILITY_PROFILE"); }

    /** Py 220~226: REAL + 입력 미반영 + REUSED, Before=After */
    static Map<String, Object> realReusedEqual() {
        Map<String, Object> p = realize(p17());
        noProgram(p);
        for (Object w : l(p.get("weekly_predictions"))) {
            o(w).put("baseline", obj(o(w), "with_program").get("estimate"));
            obj(o(w), "comparison").put("absolute_change", 0); obj(o(w), "comparison").put("percent_change", 0.0);
        }
        Object total = obj(p, "period_summary").get("with_program_total");
        obj(p, "baseline").put("period_total", total);
        obj(p, "period_summary").put("baseline_total", total);
        obj(p, "comparison").put("absolute_change", 0); obj(p, "comparison").put("percent_change", 0.0);
        run(p, 1).put("run_status", "REUSED_WITH_PROGRAM"); run(p, 1).put("reason_code", "PROGRAM_FEATURES_NOT_APPLIED");
        return p;
    }

    // ---------- 실행·단언
    ResultCheck check(ExpectedRun ex, String status, DataMode mode, Map<String, Object> p) {
        return rv.check(ex, new AiDtos.JobResult(ex.aiJobId(), ex.simulationId(), status, mode, ORIGIN, p));
    }
    ResultCheck mock(Map<String, Object> p) { return check(EX, "COMPLETED", DataMode.MOCK, p); }
    ResultCheck real(Map<String, Object> p) { return check(EX_REAL, "COMPLETED", DataMode.REAL, p); }

    static void noSafetyNet(ResultCheck c) {
        assertNotNull(c);
        assertTrue(c.violations().stream().noneMatch(x -> x.startsWith(EnvelopeAiResultValidator.SAFETY_NET)),
                () -> "safety net hit: " + c.violations());
    }

    static void passes(ResultCheck c) { noSafetyNet(c); assertTrue(c.ok(), () -> c.violations().toString()); }

    /** 거절 + 해당 경로("경로: 사유")의 violation이 있다. */
    static void rejectedAt(ResultCheck c, String path) {
        noSafetyNet(c);
        assertFalse(c.ok(), "expected rejection at " + path);
        assertTrue(c.violations().stream().anyMatch(x -> x.startsWith(path + ": ")), () -> "no violation at " + path + ": " + c.violations());
    }

    static Map<String, Object> mut(Map<String, Object> p, Consumer<Map<String, Object>> fn) { fn.accept(p); return p; }

    // ======================================================================
    @Nested @DisplayName("Fixtures: 통과해야 하는 결과")
    class Fixtures {
        @Test void accepts17() { passes(mock(p17())); }
        @Test void accepts11Public() { passes(mock(pub("11_simulation_result_response.json"))); }
        @Test void accepts25BeforeUnavailable() { passes(mock(p25())); }
        @Test void accepts26Fallback() { passes(check(EX, "FALLBACK", DataMode.MOCK, ai("26_internal_job_result_fallback.json"))); }
        @Test @DisplayName("Py 190: REAL 형태 통과") void acceptsRealShaped() { passes(real(realize(p17()))); }
        @Test @DisplayName("Py 226: REAL 입력 미반영 + REUSED, Before=After 통과") void acceptsRealReusedEqual() { passes(real(realReusedEqual())); }
    }

    @Nested @DisplayName("Repro: 이전 구현이 예외를 던지던 6건")
    class Repro {
        @Test void repro1_weekMissing() { rejectedAt(mock(mut(p17(), p -> week(p, 0).remove("week"))), "weekly_predictions[0].week"); }
        @Test void repro2_notRunNoComparison() {
            Map<String, Object> p = p25();
            assertEquals("NOT_RUN", run(p, 1).get("run_status"));
            week(p, 0).remove("comparison");
            rejectedAt(mock(p), "weekly_predictions[0].comparison");
        }
        @Test void repro3_weekNumber() { rejectedAt(mock(mut(p17(), p -> week(p, 0).put("week", 202611))), "weekly_predictions[0].week"); }
        @Test void repro4_weeksObject() { rejectedAt(mock(mut(p17(), p -> p.put("weekly_predictions", new LinkedHashMap<>()))), "weekly_predictions"); }
        @Test void repro5_baselineString() { rejectedAt(mock(mut(p17(), p -> p.put("baseline", "MODEL_WITHOUT_PROGRAM"))), "baseline"); }
        @Test void repro6_runsStrings() {
            rejectedAt(mock(mut(p17(), p -> p.put("scenario_runs", new ArrayList<>(List.of("WITH_PROGRAM", "WITHOUT_PROGRAM"))))), "scenario_runs[0]");
        }
    }

    @Nested @DisplayName("PythonNegatives: check_contract.py 194~218행 21건")
    class PythonNegatives {
        Map<String, Object> pub11() { return pub("11_simulation_result_response.json"); }

        @Test void neg01_sumMismatch() { rejectedAt(mock(mut(pub11(), p -> obj(p, "period_summary").put("with_program_total", 20000))), "period_summary.with_program_total"); }
        @Test void neg02_intervalOneSided() { rejectedAt(mock(mut(pub11(), p -> obj(week(p, 0), "with_program").put("upper", 100))), "weekly_predictions[0].with_program"); }
        @Test void neg03_causalFlag() { rejectedAt(mock(mut(pub11(), p -> obj(p, "comparison").put("is_causal_effect", true))), "comparison.is_causal_effect"); }
        @Test void neg04_duplicateWeek() {
            Map<String, Object> p = pub11();
            Map<String, Object> copy = JSON.convertValue(week(p, 0), Map.class);
            l(p.get("weekly_predictions")).add(copy);
            ResultCheck c = mock(p);
            rejectedAt(c, "weekly_predictions");
            rejectedAt(c, "period_summary.week_count");
        }
        @Test void neg05_beforeDifferentModel() { rejectedAt(mock(mut(pub11(), p -> run(p, 1).put("model_version", "other_model"))), "scenario_runs[1].model_version"); }
        @Test void neg06_beforeDifferentSnapshot() { rejectedAt(mock(mut(pub11(), p -> run(p, 1).put("data_snapshot_id", "other_snapshot"))), "scenario_runs[1].data_snapshot_id"); }
        @Test void neg07_beforeDifferentOrigin() { rejectedAt(mock(mut(pub11(), p -> run(p, 1).put("forecast_origin", "2026-10-01"))), "scenario_runs[1].forecast_origin"); }
        @Test void neg08_beforeDifferentTargetWeeks() {
            rejectedAt(mock(mut(pub11(), p -> run(p, 1).put("target_week_start_dates", new ArrayList<>(List.of("2026-11-16"))))), "scenario_runs[1].target_week_start_dates");
        }
        @Test void neg09_beforeDidNotExcludeNewProgram() {
            rejectedAt(mock(mut(pub11(), p -> run(p, 1).put("excluded_feature_groups", new ArrayList<>()))), "scenario_runs[1].excluded_feature_groups");
        }
        @Test void neg10_wrongBaselineMethod() { rejectedAt(mock(mut(pub11(), p -> obj(p, "baseline").put("method", "HISTORICAL_REFERENCE"))), "baseline.method"); }
        @Test void neg11_beforeNullButComparisonNumeric() { rejectedAt(mock(mut(p25(), p -> obj(p, "comparison").put("absolute_change", 1))), "comparison"); }
        @Test void neg12_beforeNullButWeekValue() { rejectedAt(mock(mut(p25(), p -> week(p, 0).put("baseline", 8200))), "weekly_predictions[0].baseline"); }
        @Test void neg13_completedDifferentExecutedModel() { rejectedAt(mock(mut(pub11(), p -> p.put("executed_model_version", "mock_fallback_1.3"))), "executed_model_version"); }

        Map<String, Object> fbNoReason() {
            Map<String, Object> p = pub11();
            p.put("executed_model_version", "mock_fallback_1.3");
            run(p, 0).put("model_version", "mock_fallback_1.3"); run(p, 1).put("model_version", "mock_fallback_1.3");
            return p;
        }
        @Test void neg14_fallbackWithoutReason() { rejectedAt(check(EX, "FALLBACK", DataMode.MOCK, fbNoReason()), "fallback_reason_code"); }
        @Test void neg15_fallbackModelNotAllowed() {
            Map<String, Object> p = fbNoReason();
            p.put("fallback_reason_code", "X"); p.put("executed_model_version", "unlisted");
            run(p, 0).put("model_version", "unlisted"); run(p, 1).put("model_version", "unlisted");
            rejectedAt(check(EX, "FALLBACK", DataMode.MOCK, p), "executed_model_version");
        }
        @Test void neg16_mockClaimsValidated() {
            rejectedAt(mock(mut(pub11(), p -> { obj(p, "baseline").put("validation_status", "VALIDATED"); obj(p, "baseline").put("provenance", "MODEL"); })), "baseline.validation_status");
        }
        @Test void neg17_realBeforeNotValidated() { rejectedAt(real(mut(realize(pub11()), p -> obj(p, "baseline").put("validation_status", "NOT_VALIDATED"))), "baseline.validation_status"); }
        @Test void neg18_realMockFixed() { rejectedAt(real(mut(realize(pub11()), p -> obj(p, "target_definition").put("point_estimate_type", "MOCK_FIXED"))), "target_definition.point_estimate_type"); }
        @Test void neg19_realUnappliedBeforeDiffers() { rejectedAt(real(mut(realize(pub11()), EnvelopeAiResultValidatorTest::noProgram)), "scenario_runs[1]"); }
        @Test void neg20_closedDateStillCounted() {
            NormalizedScenario s = EX.scenario();
            NormalizedScenario.Schedule o = s.operatingSchedule();
            NormalizedScenario closed = new NormalizedScenario(s.programName(), s.eventType(), s.description(), s.facilityId(), s.startDate(), s.endDate(),
                    new NormalizedScenario.Schedule(o.daysOfWeek(), o.startTime(), o.endTime(), List.of(LocalDate.parse("2026-11-22"))),
                    s.fee(), s.indoorOutdoor(), s.targetAudience(), s.confirmedAttributes());
            ExpectedRun ex = new ExpectedRun(EX.simulationId(), EX.aiJobId(), ORIGIN, DataMode.MOCK, EX.modelVersion(), EX.dataSnapshotId(),
                    EX.fallbackModelVersions(), closed);
            rejectedAt(check(ex, "COMPLETED", DataMode.MOCK, pub11()), "weekly_predictions[0].week.program_operating_days");
        }
        @Test void neg21_missingModelConditionalDifference() {
            rejectedAt(mock(mut(pub11(), p -> l(p.get("limitations")).removeIf(x -> "MODEL_CONDITIONAL_DIFFERENCE".equals(o(x).get("code"))))), "limitations");
        }
    }

    @Nested @DisplayName("ExtraRules: 21건이 다루지 않는 규칙")
    class ExtraRules {
        AiDtos.JobResult env(String job, String sim, DataMode mode, LocalDate origin) {
            return new AiDtos.JobResult(job, sim, "COMPLETED", mode, origin, p17());
        }
        @Test void extra_e1_simulationId() { rejectedAt(rv.check(EX, env(EX.aiJobId(), "SIM_X", DataMode.MOCK, ORIGIN)), "simulation_id"); }
        @Test void extra_e2_dataMode() { rejectedAt(rv.check(EX, env(EX.aiJobId(), EX.simulationId(), DataMode.REAL, ORIGIN)), "data_mode"); }
        @Test void extra_e2_origin() { rejectedAt(rv.check(EX, env(EX.aiJobId(), EX.simulationId(), DataMode.MOCK, ORIGIN.plusDays(1))), "forecast_origin"); }
        @Test void extra_e3_unexpectedStatus() { rejectedAt(check(EX, "RUNNING", DataMode.MOCK, p17()), "status"); }
        @Test void extra_r02_modelVersion() { rejectedAt(mock(mut(p17(), p -> p.put("model_version", "x"))), "model_version"); }
        @Test void extra_r02_snapshot() { rejectedAt(mock(mut(p17(), p -> p.put("data_snapshot_id", "x"))), "data_snapshot_id"); }
        @Test void extra_r06_emptyWeeks() { rejectedAt(mock(mut(p17(), p -> l(p.get("weekly_predictions")).clear())), "weekly_predictions"); }
        @Test void extra_r09_unsorted() {
            ResultCheck c = mock(mut(p17(), p -> Collections.reverse(l(p.get("weekly_predictions")))));
            rejectedAt(c, "weekly_predictions");
            assertTrue(c.violations().contains("weekly_predictions: week.start_date 오름차순이 아님"), c.violations().toString());
        }
        @Test void extra_r11_requestedDates() { rejectedAt(mock(mut(p17(), p -> obj(p, "period_summary").put("requested_start_date", "2026-11-17"))), "period_summary.requested_start_date"); }
        @Test void extra_r12_aggregatedDates() { rejectedAt(mock(mut(p17(), p -> obj(p, "period_summary").put("aggregated_end_date", "2026-11-28"))), "period_summary.aggregated_end_date"); }
        @Test void extra_r13_noteCode() { rejectedAt(mock(mut(p17(), p -> obj(p, "period_summary").put("aggregation_note_code", "X"))), "period_summary.aggregation_note_code"); }
        @Test void extra_r14_weekLength() { rejectedAt(mock(mut(p17(), p -> obj(week(p, 0), "week").put("end_date", "2026-11-23"))), "weekly_predictions[0].week"); }
        @Test void extra_r15_overlapStart() { rejectedAt(mock(mut(p17(), p -> obj(week(p, 0), "week").put("overlap_start_date", "2026-11-17"))), "weekly_predictions[0].week.overlap_start_date"); }
        @Test void extra_r16_overlapEnd() { rejectedAt(mock(mut(p17(), p -> obj(week(p, 0), "week").put("overlap_end_date", "2026-11-21"))), "weekly_predictions[0].week.overlap_end_date"); }
        @Test void extra_r18_emptyOperatingDays() {
            ResultCheck c = mock(mut(p17(), p -> obj(week(p, 0), "week").put("program_operating_days", new ArrayList<>())));
            assertTrue(c.violations().contains("weekly_predictions[0].week.program_operating_days: 운영일 없는 주는 빼야 함"), c.violations().toString());
            noSafetyNet(c);
        }
        @Test void extra_r20_weekIntervalReason() {
            rejectedAt(mock(mut(p17(), p -> obj(week(p, 0), "with_program").put("interval_reason_code", null))), "weekly_predictions[0].with_program.interval_reason_code");
        }
        @Test void extra_r21_intervalOrder() {
            ResultCheck c = mock(mut(p17(), p -> { obj(week(p, 0), "with_program").put("lower", 9700); obj(week(p, 0), "with_program").put("upper", 9800); }));
            assertTrue(c.violations().contains("weekly_predictions[0].with_program: 0≤lower≤estimate≤upper가 아님"), c.violations().toString());
            noSafetyNet(c);
        }
        @Test void extra_r22_periodOneSided() { rejectedAt(mock(mut(p17(), p -> obj(p, "period_summary").put("upper", 100))), "period_summary"); }
        @Test void extra_r23_periodIntervalReason() { rejectedAt(mock(mut(p17(), p -> obj(p, "period_summary").put("interval_reason_code", null))), "period_summary.interval_reason_code"); }
        @Test void extra_r24_duplicateRun() { rejectedAt(mock(mut(p17(), p -> l(p.get("scenario_runs")).add(JSON.convertValue(run(p, 1), Map.class)))), "scenario_runs"); }
        @Test void extra_r25_withNotExecuted() { rejectedAt(mock(mut(p17(), p -> run(p, 0).put("run_status", "NOT_RUN"))), "scenario_runs[0].run_status"); }
        @Test void extra_r26_withTargetWeeks() {
            rejectedAt(mock(mut(p17(), p -> run(p, 0).put("target_week_start_dates", new ArrayList<>(List.of("2026-11-16"))))), "scenario_runs[0].target_week_start_dates");
        }
        @Test void extra_r28_notRunWithModel() { rejectedAt(mock(mut(p25(), p -> run(p, 1).put("model_version", "mock_fixture_1.3"))), "scenario_runs[1].model_version"); }
        @Test void extra_r30_unavailableMetricMissing() { rejectedAt(mock(mut(p25(), p -> p.put("unavailable_metrics", new ArrayList<>()))), "unavailable_metrics"); }
        @Test void extra_r32_featureSetVersion() { rejectedAt(mock(mut(p17(), p -> run(p, 1).put("feature_set_version", "other"))), "scenario_runs[1].feature_set_version"); }
        @Test void extra_r33_executedButNullBaseline() { rejectedAt(mock(mut(p17(), p -> week(p, 0).put("baseline", null))), "weekly_predictions[0].baseline"); }
        @Test void extra_r35_selectionRule() { rejectedAt(mock(mut(p17(), p -> obj(p, "baseline").put("selection_rule", "X"))), "baseline.selection_rule"); }
        @Test void extra_r36_baselineTotal() { rejectedAt(mock(mut(p17(), p -> obj(p, "baseline").put("period_total", 17201))), "baseline.period_total"); }
        @Test void extra_r37_nullTotalNoReason() { rejectedAt(mock(mut(p25(), p -> obj(p, "baseline").put("reason_code", null))), "baseline.reason_code"); }
        @Test void extra_r39_mockEstimateType() { rejectedAt(mock(mut(p17(), p -> obj(p, "target_definition").put("point_estimate_type", "MEAN"))), "target_definition.point_estimate_type"); }
        @Test void extra_r40_mockValidationMetrics() { rejectedAt(mock(mut(p17(), p -> p.put("validation_metrics", new LinkedHashMap<>()))), "validation_metrics"); }
        @Test void extra_r41_mockOnlyMissing() {
            ResultCheck c = mock(mut(p17(), p -> l(p.get("limitations")).removeIf(x -> "MOCK_ONLY".equals(o(x).get("code")))));
            assertTrue(c.violations().contains("limitations: MOCK_ONLY 없음"), c.violations().toString());
            noSafetyNet(c);
        }
        @Test void extra_r42_realWeekMock() { rejectedAt(real(mut(realize(p17()), p -> week(p, 0).put("provenance", "MOCK"))), "weekly_predictions[0].provenance"); }
        @Test void extra_r46_reusedButDifferent() { rejectedAt(real(mut(realReusedEqual(), p -> week(p, 0).put("baseline", 1))), "weekly_predictions[0].baseline"); }
        @Test void extra_r49_absoluteChange() { rejectedAt(mock(mut(p17(), p -> obj(week(p, 0), "comparison").put("absolute_change", 1401))), "weekly_predictions[0].comparison.absolute_change"); }
        @Test void extra_r50_zeroBaseline() {
            ResultCheck c = mock(mut(p17(), p -> week(p, 0).put("baseline", 0)));
            assertTrue(c.violations().contains("weekly_predictions[0].comparison: Before 0이면 percent_change null + ZERO_BASELINE"), c.violations().toString());
            noSafetyNet(c);
        }
        @Test void extra_r51_percentChange() { rejectedAt(mock(mut(p17(), p -> obj(week(p, 0), "comparison").put("percent_change", 17.5))), "weekly_predictions[0].comparison.percent_change"); }
        @Test void extra_r52_notCausalMissing() {
            ResultCheck c = mock(mut(p17(), p -> l(p.get("limitations")).removeIf(x -> "NOT_CAUSAL".equals(o(x).get("code")))));
            assertTrue(c.violations().contains("limitations: NOT_CAUSAL 없음"), c.violations().toString());
            noSafetyNet(c);
        }
        @Test void extra_r53_analogCount() {
            rejectedAt(mock(mut(p17(), p -> p.put("historical_analogs", new ArrayList<>(List.of(new LinkedHashMap<>(Map.of("event_id", "A"))))))), "data_quality.analog_count");
        }
        @Test void extra_r54_duplicateAnalog() {
            rejectedAt(mock(mut(p17(), p -> {
                p.put("historical_analogs", new ArrayList<>(List.of(new LinkedHashMap<>(Map.of("event_id", "A")), new LinkedHashMap<>(Map.of("event_id", "A")))));
                obj(p, "data_quality").put("analog_count", 2);
            })), "historical_analogs[1].event_id");
        }
    }

    @Nested @DisplayName("NeverThrows: 어떤 입력에도 RuntimeException이 밖으로 나가지 않는다")
    class NeverThrows {
        static final Object[] JUNK = {null, "x", "", 202611, -1, 1.5, Double.NaN, Double.POSITIVE_INFINITY, true, false,
                new java.math.BigInteger("123456789012345678901234567890"), Map.of(), List.of(), List.of("WITH_PROGRAM"), List.of(1, 2)};

        @Test @DisplayName("안전망은 숨기지 않고 violation으로 드러난다(접근 시 예외를 던지는 Map)")
        void safetyNetVisible() {
            Map<String, Object> hostile = new LinkedHashMap<>(p17()) {
                @Override public Object get(Object key) { throw new IllegalStateException("boom"); }
            };
            ResultCheck c = mock(hostile);
            assertFalse(c.ok());
            assertEquals(List.of(EnvelopeAiResultValidator.SAFETY_NET + "IllegalStateException"),
                    c.violations().stream().filter(x -> x.startsWith(EnvelopeAiResultValidator.SAFETY_NET)).toList());
        }

        @Test void nullInputs() {
            noSafetyNet(rv.check(null, null));
            noSafetyNet(rv.check(EX, null));
            noSafetyNet(rv.check(null, new AiDtos.JobResult(null, null, null, null, null, null)));
            noSafetyNet(rv.check(EX, new AiDtos.JobResult(null, null, null, null, null, null)));
            noSafetyNet(rv.check(new ExpectedRun(null, null, null, null, null, null, null, null), new AiDtos.JobResult(null, null, "COMPLETED", null, null, p17())));
            noSafetyNet(check(EX, null, DataMode.MOCK, p17()));
            noSafetyNet(mock(new LinkedHashMap<>()));
            ExpectedRun noScenario = new ExpectedRun(EX.simulationId(), EX.aiJobId(), ORIGIN, DataMode.MOCK, EX.modelVersion(),
                    EX.dataSnapshotId(), EX.fallbackModelVersions(), null);
            rejectedAt(check(noScenario, "COMPLETED", DataMode.MOCK, p17()), "expected.scenario");
        }

        @Test @DisplayName("고정 seed 500회 무작위 구조 변형: 예외 0, 안전망 0")
        void randomStructuralMutations() {
            Random rnd = new Random(20261024L);
            List<String> bases = List.of("17", "25", "26", "11");
            int hits = 0, rejected = 0;
            List<String> examples = new ArrayList<>();
            for (int n = 0; n < 500; n++) {
                String b = bases.get(rnd.nextInt(bases.size()));
                Map<String, Object> p = switch (b) {
                    case "17" -> p17();
                    case "25" -> p25();
                    case "26" -> ai("26_internal_job_result_fallback.json");
                    default -> pub("11_simulation_result_response.json");
                };
                List<String> applied = new ArrayList<>();
                int k = 1 + rnd.nextInt(3);
                for (int j = 0; j < k; j++) applied.add(mutate(p, rnd));
                String status = b.equals("26") ? "FALLBACK" : "COMPLETED";
                DataMode mode = rnd.nextInt(5) == 0 ? DataMode.REAL : DataMode.MOCK;
                ExpectedRun ex = mode == DataMode.REAL ? EX_REAL : EX;
                ResultCheck c = assertDoesNotThrow(() -> check(ex, status, mode, p));
                assertNotNull(c);
                if (!c.ok()) rejected++;
                if (c.violations().stream().anyMatch(x -> x.startsWith(EnvelopeAiResultValidator.SAFETY_NET))) {
                    hits++;
                    if (examples.size() < 5) examples.add(b + " " + applied + " → " + c.violations());
                }
            }
            System.out.println("NeverThrows: 500 runs, rejected=" + rejected + ", safety-net hits=" + hits + (examples.isEmpty() ? "" : " examples=" + examples));
            assertEquals(0, hits, () -> "safety net hit; examples: " + examples);
        }

        /** 트리의 무작위 컨테이너 하나를 골라 키 삭제·값 교체·원소 추가/삭제. 적용한 변형을 "경로 op" 문자열로 돌려준다. */
        static String mutate(Map<String, Object> root, Random rnd) {
            List<Object[]> slots = new ArrayList<>();   // {container, key or index, path}
            collect(root, "", slots);
            Object[] s = slots.get(rnd.nextInt(slots.size()));
            Object junk = JUNK[rnd.nextInt(JUNK.length)];
            if (junk instanceof Map<?, ?> m) junk = new LinkedHashMap<>(m);
            if (junk instanceof List<?> l) junk = new ArrayList<>(l);
            int op = rnd.nextInt(3);
            if (s[0] instanceof Map<?, ?>) {
                Map<String, Object> m = o(s[0]);
                if (op == 0) { m.remove(s[1]); return s[2] + " del"; }
                m.put((String) s[1], junk); return s[2] + " = " + junk;
            }
            List<Object> l = l(s[0]);
            int i = (Integer) s[1];
            if (op == 0) { l.remove(i); return s[2] + " del"; }
            if (op == 1) { l.add(junk); return s[2] + " append " + junk; }
            l.set(i, junk); return s[2] + " = " + junk;
        }

        static void collect(Object node, String path, List<Object[]> slots) {
            if (node instanceof Map<?, ?> m) {
                for (Object k : new ArrayList<>(m.keySet())) {
                    String p = path.isEmpty() ? (String) k : path + "." + k;
                    slots.add(new Object[]{m, k, p});
                    collect(m.get(k), p, slots);
                }
            } else if (node instanceof List<?> l) {
                for (int i = 0; i < l.size(); i++) {
                    slots.add(new Object[]{l, i, path + "[" + i + "]"});
                    collect(l.get(i), path + "[" + i + "]", slots);
                }
            }
        }
    }
}
