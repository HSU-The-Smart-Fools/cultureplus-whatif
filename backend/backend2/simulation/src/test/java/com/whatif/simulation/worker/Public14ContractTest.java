package com.whatif.simulation.worker;

import com.whatif.aiclient.stub.EnvelopeAiResultValidator;
import com.whatif.simulation.result.PublicResultContract;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static com.whatif.simulation.worker.Public14TestData.*;

class Public14ContractTest {
    @Test void public14SchemaAndTrustedAiValidatorAcceptSameSyntheticResult() {
        var sample=sample();assertEquals(List.of(),PublicResultContract.check(sample));
        var check=new EnvelopeAiResultValidator(List.of(support(false))).check(expected(),ai(sample));
        assertTrue(check.ok(),check.violations().toString());
        String composed=new PublicResultComposer(true).compose(row(),plan(),ai(sample));
        assertEquals(sample,JSON.readTree(composed));
    }
    @Test void defaultStillRejectsNewOfficialPublication() {
        assertThrows(PublicResultComposer.InvalidAiResultException.class,()->new PublicResultComposer().compose(row(),plan(),ai(sample())));
    }
    @Test void legacyResultAndLegacyFallbackRemainSupported() throws Exception {
        var legacy=JSON.readTree(AiJsonTest.example("11_simulation_result_response.json"));assertTrue(PublicResultContract.check(legacy).isEmpty());
        var fallback=(ObjectNode)legacy.deepCopy();fallback.put("status","FALLBACK");
        var prediction=JSON.readTree(AiJsonTest.example("26_internal_job_result_fallback.json")).get("prediction");
        prediction.propertyNames().forEach(k->fallback.set(k,prediction.get(k)));
        assertTrue(PublicResultContract.check(fallback).isEmpty());
    }
    @Test void validatedAfterPeriodRangeIsPreservedButBeforeAndWeeklyAreNotInvented() {
        var p=sample();var period=(ObjectNode)p.get("period_summary");period.put("lower",300);period.put("upper",360);period.putNull("interval_reason_code");
        assertTrue(PublicResultContract.check(p).isEmpty());
        var aiCheck=new EnvelopeAiResultValidator(List.of(support(true))).check(expected(),ai(p));assertTrue(aiCheck.ok(),aiCheck.violations().toString());
        assertFalse(new EnvelopeAiResultValidator(List.of(support(false))).check(expected(),ai(p)).ok());
        var out=JSON.readTree(new PublicResultComposer(true).compose(row(),plan(),ai(p)));
        assertEquals(period,out.get("period_summary"));assertFalse(out.get("baseline").has("lower"));
        assertTrue(out.get("weekly_predictions").get(0).get("with_program").get("lower").isNull());
    }
    @TestFactory Stream<DynamicTest> invalidPublicContractsAreRejected() {
        record Bad(String name,Consumer<ObjectNode> mutate) { }
        return Stream.of(
            new Bad("unknown version",p->p.put("contract_version","9.0.0")),
            new Bad("version relabeling",p->p.put("contract_version","1.3.0")),
            new Bad("MOCK relabeled REAL",p->p.put("data_mode","MOCK")),
            new Bad("wrong unit",p->((ObjectNode)p.get("target_definition")).put("unit","VISITS")),
            new Bad("wrong aggregation",p->((ObjectNode)p.get("target_definition")).put("aggregation_unit","CULTUREPLUS_WEEK")),
            new Bad("Before missing",p->((ObjectNode)p.get("weekly_predictions").get(0)).remove("baseline")),
            new Bad("Before null",p->((ObjectNode)p.get("weekly_predictions").get(0)).putNull("baseline")),
            new Bad("After missing",p->((ObjectNode)p.get("weekly_predictions").get(0).get("with_program")).remove("estimate")),
            new Bad("range key missing",p->((ObjectNode)p.get("period_summary")).remove("lower")),
            new Bad("range one-sided",p->((ObjectNode)p.get("period_summary")).put("lower",300)),
            new Bad("range unavailable reason missing",p->((ObjectNode)p.get("period_summary")).putNull("interval_reason_code")),
            new Bad("invalid range",p->{var s=(ObjectNode)p.get("period_summary");s.put("lower",400);s.put("upper",500);}),
            new Bad("invented Before interval",p->((ObjectNode)p.get("baseline")).put("lower",250)),
            new Bad("invented weekly interval",p->{var s=(ObjectNode)p.get("weekly_predictions").get(0).get("with_program");s.put("lower",100);s.put("upper",120);}),
            new Bad("sum mismatch",p->((ObjectNode)p.get("period_summary")).put("with_program_total",340)),
            new Bad("Before sum mismatch",p->((ObjectNode)p.get("period_summary")).put("baseline_total",310)),
            new Bad("causal claim",p->((ObjectNode)p.get("comparison")).put("is_causal_effect",true)),
            new Bad("window index missing",p->((ObjectNode)p.get("weekly_predictions").get(0).get("week")).remove("window_index")),
            new Bad("wrong window dates",p->((ObjectNode)p.get("weekly_predictions").get(0).get("week")).put("start_date","2026-11-17")),
            new Bad("wrong operating day",p->((ObjectNode)p.get("weekly_predictions").get(0).get("week")).putArray("program_operating_days").add("2026-11-16")),
            new Bad("silent ignored input",p->p.putArray("input_application")),
            new Bad("missing limits",p->p.putArray("limitations")),
            new Bad("unknown facility",p->((ObjectNode)p.get("plan").get("scenario")).put("facility_id","UNKNOWN"))
            ,new Bad("unsupported program",p->((ObjectNode)p.get("plan").get("scenario")).put("event_type","PERFORMANCE"))
        ).map(b->DynamicTest.dynamicTest(b.name(),()->{var p=sample();b.mutate().accept(p);assertFalse(PublicResultContract.check(p).isEmpty(),b.name());}));
    }
}
