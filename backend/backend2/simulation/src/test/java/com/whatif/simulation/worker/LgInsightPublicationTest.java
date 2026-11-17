package com.whatif.simulation.worker;

import com.whatif.aiclient.model.PythonAiExtensions;
import com.whatif.aiclient.model.PythonAiInsights;
import com.whatif.scenario.model.AiOptions;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.SimulationState;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationResultRepository;
import com.whatif.simulation.persistence.SimulationResultRow;
import com.whatif.simulation.result.LgInsightPublication;
import com.whatif.simulation.result.LocalPythonTestResult;
import com.whatif.simulation.result.PublicResultContract;
import com.whatif.simulation.result.SimulationResultQueryService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * LG U+ derived reference analysis is hidden from P08 until public release is confirmed, without touching the stored
 * result, the prediction or model-only analyses. Stored samples are built with the production projection code
 * (PythonAiInsights + PythonAiExtensions), so the shapes are the ones P08 really serves. All values are synthetic.
 */
class LgInsightPublicationTest {
    static final String REASON = LgInsightPublication.REASON;

    /** Raw Python-shaped result with every LG-derived extension block (synthetic values, synthetic district). */
    static ObjectNode raw(String goalWhat) {
        var J = PythonSyncPublicContractTest.JSON;
        var r = (ObjectNode) J.readTree("""
            {"segments":{"sample_quality":"OK",
               "top":[{"segment":"20대 여성","expected_visitor_share_pct":12.5,"lg_presence_share_pct":10.0}],
               "all":[{"segment":"20대 여성","expected_visitor_share_pct":12.5,"lg_presence_share_pct":10.0}]},
             "simulation":{
               "target_audience":{"label":"20대 여성","share_pct":12.5,"baseline":100,"with_program":110,
                  "visitor_weighted":{"share_pct":11.0,"baseline":90,"with_program":99}},
               "lgu_insights":{"catchment":{"seoul_share_pct":80.0,"outside_seoul_share_pct":20.0,
                  "top_districts":[{"district":"가상합성구","share_pct":10.0}]}}},
             "goal_probability":{"goal":30000,"what":"__WHAT__","predicted":28000,"probability_pct":40.0,"reading":"반반"},
             "recommended_plan":{"status":"COMPLETED","tier":"A","adopted_changes":1,"verdict":"1개 항목 조정 권장",
               "recommended_plan":{"start_date":"2026-11-23","end_date":"2026-12-06","operating_days":4},
               "result":{"current":{"visitors":300,"operating_days":4,"target_visitors":40,"goal_probability_pct":40.0},
                         "recommended":{"visitors":330,"operating_days":4,"target_visitors":45,"goal_probability_pct":45.0}}}}
            """.replace("__WHAT__", goalWhat));
        return r;
    }

    /** Valid stored compat .2 result (passes PublicResultContract) carrying the projected extension blocks. */
    static ObjectNode stored(String goalWhat) {
        var r = PythonSyncPublicContractTest.sample();
        r.put("contract_version", PythonAiInsights.PUBLIC_VERSION);
        var sc = r.at("/plan/scenario");
        var insight = PythonAiInsights.extract(PythonSyncPublicContractTest.JSON.createObjectNode(),
                sc.get("start_date").asString(), sc.get("end_date").asString());
        insight.put("contract_version", "python-ai-insights.2");
        insight.set("extensions", PythonAiExtensions.extract(raw(goalWhat), new AiOptions(false, null, 30000L)));
        r.set("ai_insights", insight);
        assertEquals(List.of(), PublicResultContract.check(r), "fixture must be a valid stored result");
        return r;
    }

    static JsonNode ext(JsonNode result) {
        JsonNode identity = result.has("compatibility_result") ? result.get("compatibility_result") : result;
        return identity.path("ai_insights").path("extensions");
    }

    @Test void fixtureReallyPublishesLgBlocksBeforeTheGate() {
        var blocks = ext(stored("총 관람객")).path("blocks");
        for (String k : List.of("segments", "simulation.target_audience", "simulation.lgu_insights", "goal_probability", "recommended_plan"))
            assertTrue(blocks.has(k), k);
    }

    @Test void hiddenRemovesOnlyLgDerivedContentAndKeepsEverythingElse() {
        var stored = stored("총 관람객");
        var before = stored.deepCopy();
        var out = new LgInsightPublication(false).apply(stored);

        assertEquals(before, stored, "stored result must not be mutated");
        var e = ext(out);
        for (String k : List.of("segments", "simulation.target_audience", "simulation.lgu_insights")) {
            assertFalse(e.path("blocks").has(k), k);
            assertEquals(REASON, e.path("availability").path(k).asString(), k);
        }
        // Model-only total goal stays; plan keeps visitors and total-goal probability, drops LG target count.
        assertEquals("총 관람객", e.at("/blocks/goal_probability/what").asString());
        for (String side : List.of("current", "recommended")) {
            var row = e.at("/blocks/recommended_plan/result/" + side);
            assertFalse(row.has("target_visitors"), side);
            assertTrue(row.has("visitors") && row.has("goal_probability_pct"), side);
        }
        // Nothing outside the LG fields changes: prediction, plan, model-only insights, interview, decision_card.
        var o = (ObjectNode) out.deepCopy();
        var b = (ObjectNode) before.deepCopy();
        for (var n : List.of(o, b)) ((ObjectNode) n.get("ai_insights")).remove("extensions");
        assertEquals(b, o);
        assertEquals(ext(before).path("blocks").path("interview"), e.path("blocks").path("interview"));
        assertEquals("WITHHELD_UNREVIEWED_FREE_TEXT", e.at("/availability/decision_card").asString());
        assertEquals(ext(before).path("request"), e.path("request"));
        // No synthetic LG value leaks anywhere in the response.
        String text = out.toString();
        assertFalse(text.contains("가상합성구"));
        assertFalse(text.contains("lg_presence_share_pct"));
        assertFalse(text.contains("visitor_weighted"));
    }

    @Test void targetAudienceGoalIsLgDerivedAndHiddenWithItsPlanProbability() {
        var out = new LgInsightPublication(false).apply(stored("목표층 인원"));
        var e = ext(out);
        assertFalse(e.path("blocks").has("goal_probability"));
        assertEquals(REASON, e.at("/availability/goal_probability").asString());
        for (String side : List.of("current", "recommended")) {
            var row = e.at("/blocks/recommended_plan/result/" + side);
            assertFalse(row.has("goal_probability_pct"), side);
            assertFalse(row.has("target_visitors"), side);
            assertTrue(row.has("visitors"), side);
        }
    }

    @Test void publicReleaseServesTheStoredResultUnchanged() {
        var stored = stored("목표층 인원");
        assertSame(stored, new LgInsightPublication(true).apply(stored));
    }

    @Test void resultsWithoutLgContentAreReturnedAsIs() {
        var plain = PythonSyncPublicContractTest.sample();
        assertSame(plain, new LgInsightPublication(false).apply(plain));
        var insightsOnly = PythonInsightsPublicContractTest.sample();
        assertSame(insightsOnly, new LgInsightPublication(false).apply(insightsOnly));
    }

    /** Stored result whose extension carries a reviewed decision_card (goal row + LG target row; synthetic). */
    static ObjectNode storedWithCard(String goalWhat) {
        var r = PythonSyncPublicContractTest.sample();
        r.put("contract_version", PythonAiInsights.PUBLIC_VERSION);
        var sc = r.at("/plan/scenario");
        var raw = raw(goalWhat);
        var card = raw.putObject("decision_card"); card.put("tier", "A");
        var rows = card.putArray("rows");
        rows.addObject().put("question", "목표 인원을 달성할 수 있나").put("answer", goalWhat + " 30,000명 목표 → 달성 확률 약 40% (반반, 예측 28,000명)").put("lg", "가상합성구").put("reliability", "ECE 0.013");
        rows.addObject().put("question", "누가 올까 / 목표층 규모").put("answer", "목표층 약 99명(비중 11%)").put("lg", "가상합성구");
        var insight = PythonAiInsights.extract(PythonSyncPublicContractTest.JSON.createObjectNode(), sc.get("start_date").asString(), sc.get("end_date").asString());
        insight.put("contract_version", "python-ai-insights.2");
        insight.set("extensions", PythonAiExtensions.extract(raw, new AiOptions(false, null, 30000L), insight.path("blocks"), java.time.LocalDate.of(2026, 11, 16)));
        r.set("ai_insights", insight);
        assertEquals(List.of(), PublicResultContract.check(r), "fixture must be a valid stored result");
        assertEquals(2, ext(r).at("/blocks/decision_card/rows").size());
        return r;
    }

    @Test void hiddenDropsLgDecisionRowsAndKeepsSimulatorRows() {
        var stored = storedWithCard("총 관람객");
        var before = stored.deepCopy();
        var e = ext(new LgInsightPublication(false).apply(stored));
        assertEquals(before, stored, "stored result must not be mutated");
        var rows = e.at("/blocks/decision_card/rows");
        assertEquals(1, rows.size());
        assertEquals("SIMULATOR", rows.get(0).path("basis").asString());
        assertEquals("PROVIDED_ALLOWLISTED_FIELDS_ONLY", e.at("/availability/decision_card").asString());
        assertFalse(e.toString().contains("목표층 약"));
        assertFalse(e.toString().contains("ECE"));
    }

    @Test void hiddenWithOnlyLgDecisionRowsWithholdsTheWholeCard() {
        var e = ext(new LgInsightPublication(false).apply(storedWithCard("목표층 인원")));
        assertFalse(e.path("blocks").has("decision_card"));
        assertEquals(REASON, e.at("/availability/decision_card").asString());
    }

    @Test void releasedShowsAllReviewedDecisionRowsUnchanged() {
        var stored = storedWithCard("목표층 인원");
        var out = new LgInsightPublication(true).apply(stored);
        assertSame(stored, out);
        assertEquals(List.of("LG_REFERENCE", "LG_REFERENCE"), ext(out).at("/blocks/decision_card/rows").valueStream().map(x -> x.path("basis").asString()).toList());
        assertFalse(ext(out).at("/blocks/decision_card").toString().contains("가상합성구"), "raw LG cell never stored");
    }

    @Test void unapprovedLocalEnvelopeIsFilteredInside() {
        var wrapped = (ObjectNode) PythonSyncPublicContractTest.JSON.readTree(LocalPythonTestResult.wrap(stored("총 관람객").toString()));
        assertEquals(List.of(), PublicResultContract.check(wrapped));
        var out = new LgInsightPublication(false).apply(wrapped);
        assertEquals(wrapped.get("verification"), out.get("verification"), "unapproved markers stay");
        assertFalse(ext(out).path("blocks").has("simulation.lgu_insights"));
        assertEquals(REASON, ext(out).at("/availability/segments").asString());
    }

    @Test void p08HidesByDefaultAndShowsWhenReleased() {
        var row = Public14TestData.update(Public14TestData.row(), new SimulationState(SimulationStatus.COMPLETED, 100, null, null, null),
                null, DispatchState.DONE, null, Public14TestData.row().version() + 1);
        var stored = stored("총 관람객");
        stored.put("simulation_id", row.simulationId());
        stored.put("data_mode", row.dataMode().name());
        var saved = new SimulationResultRow(row.simulationId(), stored.toString(), "{}", Instant.parse("2026-11-17T00:00:00Z"));
        var simulations = Public14WorkerFlowTest.proxy(SimulationRepository.class, (m, a) -> {
            if (m.equals("findById")) return Optional.of(row);
            throw new AssertionError(m);
        });
        var results = Public14WorkerFlowTest.proxy(SimulationResultRepository.class, (m, a) -> {
            if (m.equals("findBySimulationId")) return Optional.of(saved);
            throw new AssertionError(m);
        });
        var hiddenByDefault = new SimulationResultQueryService(simulations, results).find(row.simulationId());
        assertFalse(ext(hiddenByDefault).path("blocks").has("segments"));
        assertEquals(REASON, ext(hiddenByDefault).at("/availability/simulation.lgu_insights").asString());
        // P08 reads numbers as BigDecimal (no re-rounding); compare by JSON text, not node class.
        var J = PythonSyncPublicContractTest.JSON;
        assertEquals(J.readTree(stored.get("prediction").toString()), J.readTree(hiddenByDefault.get("prediction").toString()), "prediction untouched");

        var released = new SimulationResultQueryService(simulations, results, new LgInsightPublication(true)).find(row.simulationId());
        assertEquals(J.readTree(saved.publicResultJson()), J.readTree(released.toString()), "released = stored result");
    }
}
