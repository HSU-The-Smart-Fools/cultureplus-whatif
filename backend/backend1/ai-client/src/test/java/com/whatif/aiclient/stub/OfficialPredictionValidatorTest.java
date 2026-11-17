package com.whatif.aiclient.stub;

import com.whatif.aiclient.OfficialContractSample;
import com.whatif.aiclient.api.ExpectedRun;
import com.whatif.aiclient.dto.AiDtos;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static com.whatif.aiclient.OfficialContractSample.*;
import static org.junit.jupiter.api.Assertions.*;

class OfficialPredictionValidatorTest {
    final EnvelopeAiResultValidator validator = new EnvelopeAiResultValidator(List.of(support()));

    @Test void acceptsExplicitSyntheticOfficialBundle() {
        var check = validator.check(expected(), result());
        assertTrue(check.ok(), check.violations().toString());
    }
    @Test void noProductionBundleIsApprovedByDefault() {
        assertFalse(new EnvelopeAiResultValidator().check(expected(), result()).ok());
    }
    @Test void mismatchedEnvelopeIsRejected() {
        var r = result();
        assertFalse(validator.check(expected(), new AiDtos.JobResult("other", r.simulationId(), r.status(),
                r.dataMode(), r.forecastOrigin(), r.prediction())).ok());
    }
    @Test void zeroBeforeProducesNullPercentInsteadOfInventedRate() {
        var r=result(); var p=r.prediction(); var first=objects(p.get("weekly_predictions")).getFirst();
        first.put("baseline",0);
        var c=obj(first.get("comparison")); c.put("absolute_change",110); c.put("percent_change",null); c.put("reason_code","ZERO_BASELINE");
        obj(p.get("period_summary")).put("baseline_total",200); obj(p.get("baseline")).put("period_total",200);
        obj(p.get("comparison")).put("absolute_change",130); obj(p.get("comparison")).put("percent_change",65);
        var check=validator.check(expected(),r);
        assertTrue(check.ok(),check.violations().toString());
    }
    @Test void reductionsAreNotClampedToPositiveEffects() {
        var r=result(); var p=r.prediction(); int i=1;
        for(var week:objects(p.get("weekly_predictions"))) {
            obj(week.get("with_program")).put("estimate",90*i);
            obj(week.get("comparison")).put("absolute_change",-10*i++);
            obj(week.get("comparison")).put("percent_change",-10);
        }
        obj(p.get("period_summary")).put("with_program_total",270);
        obj(p.get("comparison")).put("absolute_change",-30); obj(p.get("comparison")).put("percent_change",-10);
        var check=validator.check(expected(),r);
        assertTrue(check.ok(),check.violations().toString());
    }
    @Test void facilityClosuresComeFromTrustedBundleNotTheResult() {
        var s=support();
        var closedSunday=new com.whatif.aiclient.model.OfficialFacilityMapping.Support(s.facilityId(),s.snapshotId(),s.modelVersion(),
                s.firstDate(),s.lastDate(),java.util.Set.of(java.time.DayOfWeek.SUNDAY),java.util.Set.of(),false);
        var check=new EnvelopeAiResultValidator(List.of(closedSunday)).check(expected(),result());
        assertFalse(check.ok()); assertTrue(check.violations().stream().anyMatch(v->v.contains("operating_days")));
    }
    @Test void mappingMetadataIsImmutableAndNotFuzzyMatched() {
        assertEquals("SeMA_북서울미술관",com.whatif.aiclient.model.OfficialFacilityMapping.KEYS.get("FAC_SEMA_BUKSEOUL"));
        assertNull(com.whatif.aiclient.model.OfficialFacilityMapping.KEYS.get("북서울"));
        assertThrows(UnsupportedOperationException.class,()->com.whatif.aiclient.model.OfficialFacilityMapping.KEYS.put("unknown","unknown"));
        assertThrows(IllegalArgumentException.class,()->new EnvelopeAiResultValidator(List.of(support(),support())));
    }
    @TestFactory Stream<DynamicTest> rejectsInvalidResultsWithoutRepair() {
        record Bad(String name, Consumer<Map<String, Object>> mutate) { }
        return Stream.of(
            new Bad("wrong metric unit", p -> obj(p.get("target_definition")).put("unit", "VISITS")),
            new Bad("wrong week meaning", p -> obj(p.get("target_definition")).put("aggregation_unit", "CULTUREPLUS_WEEK")),
            new Bad("missing window", p -> objects(p.get("weekly_predictions")).remove(1)),
            new Bad("wrong window index", p -> obj(objects(p.get("weekly_predictions")).getFirst().get("week")).put("window_index", 2)),
            new Bad("missing operating day", p -> obj(objects(p.get("weekly_predictions")).getFirst().get("week")).put("program_operating_days", List.of("2026-11-21"))),
            new Bad("inconsistent total", p -> obj(p.get("period_summary")).put("with_program_total", 340)),
            new Bad("rounded source discrepancy", p -> obj(p.get("period_summary")).put("baseline_total", 310)),
            new Bad("invented weekly interval", p -> { var w=obj(objects(p.get("weekly_predictions")).getFirst().get("with_program")); w.put("lower", 100); w.put("upper", 120); }),
            new Bad("unapproved period interval", p -> { var s=obj(p.get("period_summary")); s.put("lower", 300); s.put("upper", 360); }),
            new Bad("causal claim", p -> obj(p.get("comparison")).put("is_causal_effect", true)),
            new Bad("unverified baseline mislabeled", p -> obj(p.get("baseline")).put("validation_status", "VALIDATED")),
            new Bad("copied before provenance", p -> objects(p.get("scenario_runs")).get(1).put("run_status", "REUSED_WITH_PROGRAM")),
            new Bad("silently applied operating hours", p -> objects(p.get("input_application")).stream().filter(x -> "operating_schedule".equals(x.get("field"))).findFirst().orElseThrow().put("status", "APPLIED")),
            new Bad("silently applied description", p -> objects(p.get("input_application")).stream().filter(x -> "description".equals(x.get("field"))).findFirst().orElseThrow().put("status", "APPLIED")),
            new Bad("missing disclosure", p -> p.put("input_application", List.of())),
            new Bad("future observations", p -> objects(p.get("source_cutoffs")).getFirst().put("observed_through", "2026-11-16")),
            new Bad("snapshot changed", p -> p.put("data_snapshot_id", "other")),
            new Bad("model changed", p -> p.put("executed_model_version", "other")),
            new Bad("nonfinite", p -> objects(p.get("weekly_predictions")).getFirst().put("baseline", Double.NaN)),
            new Bad("negative", p -> objects(p.get("weekly_predictions")).getFirst().put("baseline", -1)),
            new Bad("missing key", p -> p.remove("data_quality"))
        ).map(b -> DynamicTest.dynamicTest(b.name(), () -> {
            var r=result(); b.mutate().accept(r.prediction());
            var check=validator.check(expected(),r);
            assertFalse(check.ok(), b.name());
            assertTrue(check.violations().stream().noneMatch(v -> v.startsWith(EnvelopeAiResultValidator.SAFETY_NET)),check.violations().toString());
        }));
    }
    @Test void rejectsUnsupportedFacilityAndInput() {
        var ex=expected(); var sc=ex.scenario();
        var unsupported=new com.whatif.scenario.model.NormalizedScenario(sc.programName(),
                com.whatif.scenario.model.NormalizedScenario.EventType.PERFORMANCE,sc.description(),"FAC_UNKNOWN",
                sc.startDate(),sc.endDate(),sc.operatingSchedule(),sc.fee(),sc.indoorOutdoor(),sc.targetAudience(),sc.confirmedAttributes());
        assertFalse(validator.check(new ExpectedRun(ex.simulationId(),ex.aiJobId(),ex.forecastOrigin(),ex.dataMode(),
                ex.modelVersion(),ex.dataSnapshotId(),ex.fallbackModelVersions(),unsupported),result()).ok());
    }
}
