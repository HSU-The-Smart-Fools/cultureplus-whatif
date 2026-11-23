package com.whatif.aiclient.http;

import com.whatif.aiclient.OfficialContractSample;
import com.whatif.scenario.model.AiOptions;
import com.whatif.aiclient.model.DecisionCardProjection;
import com.whatif.aiclient.model.PythonAiExtensions;
import com.whatif.aiclient.model.PythonAiInsights;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/** decision_card is published only as reviewed rows whose numbers equal already-public blocks; synthetic values only. */
class DecisionCardProjectionTest {
    static final JsonMapper JSON = OfficialContractSample.JSON;
    static final LocalDate REF = LocalDate.of(2026, 11, 16);
    static final List<String> FORBIDDEN = List.of("ECE", "순위상관", "검증", "오차", "안정성", "인터뷰", "PRIVATE", "simulator", "\"lg\"", "consistency", "principles", "source_label");

    static ObjectNode blocks() {
        var b = JSON.createObjectNode();
        var bw = b.putObject("best_windows"); bw.put("objective", "with_program");
        bw.putArray("top").addObject().put("start_date", "2026-12-01").put("end_date", "2026-12-14").put("vs_current_pct", 18.4).put("reliability", "우세 가능성");
        var du = b.putObject("duration_options"); du.put("what", "총 관람객");
        var opts = du.putArray("options");
        opts.addObject().put("change_days", 7).put("change_pct", 31.6).put("visitors", 1234).put("reading", "늘어나는 기간이 현재 평균보다 비슷함 (하루 80명 vs 현재 평균 82명)");
        opts.addObject().put("change_days", -7).put("change_pct", -29.2);
        b.putObject("weekday_contribution").put("least_loss_weekday", "화").put("least_loss_per_closure_day", 71);
        b.putObject("simulation.target_audience").putObject("visitor_weighted").put("with_program", 410).put("share_pct", 22.5);
        var seg = b.putObject("segments").putArray("top");
        seg.addObject().put("segment", "30대 여성").put("expected_visitor_share_pct", 14.1);
        seg.addObject().put("segment", "40대 여성").put("expected_visitor_share_pct", 12.0);
        var d = b.putObject("simulation.lgu_insights").putObject("catchment").putArray("top_districts");
        d.addObject().put("district", "가나구").put("share_pct", 20.1);
        d.addObject().put("district", "다라시").put("share_pct", 9.5);
        return b;
    }

    static ObjectNode raw() {
        var c = JSON.createObjectNode(); c.put("tier", "A"); c.putArray("principles").add("PRIVATE_PRINCIPLE");
        var rows = c.putArray("rows");
        row(rows, "언제 여는 것이 좋은가(기간)", "2026-12-01~2026-12-14가 총 예상 관람객 기준 +18%", "우세 가능성");
        row(rows, "기간을 늘리거나 줄이면", "1주 연장 시 +32%(1,234명), 늘어나는 기간이 현재 평균보다 비슷함 (하루 80명 vs 현재 평균 82명) / 1주 단축 시 -29%", "판단 신뢰 높음(검증 적중 90%)");
        row(rows, "어느 요일에 힘을 줄까(주중/주말)", "평일을 하루 더 쉰다면 화요일 손실이 가장 작음(하루 약 71명)", "오차 0.4%p");
        row(rows, "누가 올까 / 목표층 규모", "목표층 약 410명(비중 22.5%) · 가장 많이 올 층: 30대 여성(14.1%), 40대 여성(12.0%)", "안정성 0.99");
        row(rows, "어디에·무엇으로 알릴까", "핵심 배후지 가나구 20.1%, 다라시 9.5%", "-");
        row(rows, "무엇이 걸림돌인가", "가상 인터뷰 PRIVATE_ANSWER", "-");
        return c;
    }

    static void row(tools.jackson.databind.node.ArrayNode rows, String q, String a, String rel) {
        rows.addObject().put("question", q).put("answer", a).put("simulator", "ECE 0.013 PRIVATE").put("lg", "PRIVATE_LG").put("interview", "PRIVATE_IV")
                .put("reliability", rel).put("source_label", "PRIVATE").putArray("consistency").add("PRIVATE");
    }

    @Test void keepsOnlyVerifiedRowsAndDropsClaimsAndFreeText() {
        var card = DecisionCardProjection.project(raw(), blocks(), REF);
        assertNotNull(card);
        assertEquals(5, card.path("rows").size()); // barrier/interview row withheld
        assertEquals("우세 가능성", card.at("/rows/0/reliability").asString());
        for (int i = 1; i < 5; i++) assertFalse(card.path("rows").get(i).has("reliability"));
        assertEquals(List.of("SIMULATOR", "SIMULATOR", "SIMULATOR", "LG_REFERENCE", "LG_REFERENCE"),
                card.path("rows").valueStream().map(r -> r.path("basis").asString()).toList());
        for (String f : FORBIDDEN) assertFalse(card.toString().contains(f), f);
        assertTrue(DecisionCardProjection.validStored(card, blocks()));
    }

    @Test void numberOrDateMismatchWithholdsWholeRow() {
        var r = raw(); ((ObjectNode) r.at("/rows/2")).put("answer", "평일을 하루 더 쉰다면 화요일 손실이 가장 작음(하루 약 72명)");
        ((ObjectNode) r.at("/rows/4")).put("answer", "핵심 배후지 가나구 20.1%, 다라시 9.5% · 주말 원정 PRIVATE구 3%");
        var card = DecisionCardProjection.project(r, blocks(), REF);
        assertEquals(3, card.path("rows").size());
        assertFalse(card.toString().contains("요일에 힘을"));
        assertFalse(card.toString().contains("배후지"));
    }

    @Test void pastSuggestionAndRankLabelMismatchAreWithheld() {
        var b = blocks(); ((ObjectNode) b.at("/best_windows/top/0")).put("start_date", "2026-03-01");
        var r = raw(); ((ObjectNode) r.at("/rows/0")).put("answer", "2026-03-01~2026-12-14가 총 예상 관람객 기준 +18%");
        assertFalse(DecisionCardProjection.project(r, b, REF).toString().contains("언제 여는"));
        var r2 = raw(); ((ObjectNode) r2.at("/rows/0")).put("reliability", "순위 신뢰 가능(순위상관 0.62)");
        assertFalse(DecisionCardProjection.project(r2, blocks(), REF).toString().contains("언제 여는"));
    }

    @Test void missingBlocksTierBOrBrokenInputGiveNoCard() {
        assertNull(DecisionCardProjection.project(raw(), JSON.createObjectNode(), REF));
        var b = raw(); b.put("tier", "B");
        assertNull(DecisionCardProjection.project(b, blocks(), REF));
        assertNull(DecisionCardProjection.project(JSON.createObjectNode().put("tier", "A").put("rows", "x"), blocks(), REF));
        assertNull(DecisionCardProjection.project(null, blocks(), REF));
        var noAnswer = raw(); for (JsonNode r : noAnswer.path("rows")) ((ObjectNode) r).putNull("answer");
        assertNull(DecisionCardProjection.project(noAnswer, blocks(), REF));
    }

    @Test void lowSampleDropsWhoRowEvenWhenItCrossChecks() {
        var card = DecisionCardProjection.project(raw(), blocks(), REF, true);
        assertEquals(4, card.path("rows").size());
        assertFalse(card.toString().contains("누가 올까"));
        assertFalse(card.toString().contains("30대 여성"));
        assertEquals("어디에·무엇으로 알릴까", card.at("/rows/3/question").asString()); // LG catchment row is not sex/age: kept
        var target = blocks(); ((ObjectNode) target.get("best_windows")).put("objective", "target");
        var r = raw(); ((ObjectNode) r.at("/rows/0")).put("answer", "2026-12-01~2026-12-14가 목표층 참고값 기준 +18%");
        assertEquals("LG_REFERENCE", DecisionCardProjection.project(r, target, REF).at("/rows/0/basis").asString());
        assertFalse(DecisionCardProjection.project(r, target, REF, true).toString().contains("언제 여는"));
        assertTrue(DecisionCardProjection.validStored(card, blocks(), true));
        assertFalse(DecisionCardProjection.validStored(DecisionCardProjection.project(raw(), blocks(), REF), blocks(), true));
    }

    @Test void tamperedStoredCardIsRejected() {
        var card = DecisionCardProjection.project(raw(), blocks(), REF);
        var extra = card.deepCopy(); ((ObjectNode) extra.at("/rows/0")).put("lg", "x");
        assertFalse(DecisionCardProjection.validStored(extra, blocks()));
        var edited = card.deepCopy(); ((ObjectNode) edited.at("/rows/2")).put("answer", "평일을 하루 더 쉰다면 화요일 손실이 가장 작음(하루 약 9명)");
        assertFalse(DecisionCardProjection.validStored(edited, blocks()));
        var basis = card.deepCopy(); ((ObjectNode) basis.at("/rows/4")).put("basis", "SIMULATOR");
        assertFalse(DecisionCardProjection.validStored(basis, blocks()));
    }

    @Test void extensionPublishesCardOnlyWithPublicBlocksAndValidatesStored() {
        var result = blocks(); result.set("decision_card", raw());
        var legacy = PythonAiExtensions.extract(result, new AiOptions(false, null, null));
        assertEquals("WITHHELD_UNREVIEWED_FREE_TEXT", legacy.at("/availability/decision_card").asString());
        assertFalse(legacy.path("blocks").has("decision_card"));
        var l1 = JSON.createObjectNode(); l1.set("best_windows", result.get("best_windows")); l1.set("duration_options", result.get("duration_options")); l1.set("weekday_contribution", result.get("weekday_contribution"));
        var ext = PythonAiExtensions.extract(result, new AiOptions(false, null, null), l1, REF);
        assertEquals("PROVIDED_ALLOWLISTED_FIELDS_ONLY", ext.at("/availability/decision_card").asString());
        PythonAiExtensions.validateStored(ext, l1);
        assertThrows(RuntimeException.class, () -> PythonAiExtensions.validateStored(ext)); // no public blocks to re-check against
        ((ObjectNode) ext.at("/blocks/decision_card")).put("principles", "x");
        assertThrows(RuntimeException.class, () -> PythonAiExtensions.validateStored(ext, l1));
    }

    /** Optional: FINAL Python v3.2 raw responses kept locally (not in git). Writes counts only, never values. */
    @Test void realPythonResponsesWhenProvided() throws Exception {
        String dir = System.getenv("DECISION_CARD_PROBE_DIR"), outFile = System.getenv("DECISION_CARD_PROBE_OUT");
        Assumptions.assumeTrue(dir != null && outFile != null);
        var report = new StringBuilder();
        try (var files = Files.list(Path.of(dir))) {
            for (Path f : files.sorted().toList()) {
                JsonNode result = JSON.readTree(Files.readString(f, StandardCharsets.UTF_8)).path("result");
                var l1 = PythonAiInsights.extract(result, "2026-11-23", "2026-12-06");
                var ext = PythonAiExtensions.extract(result, new AiOptions(false, null, null), l1.path("blocks"), REF);
                PythonAiExtensions.validateStored(ext, l1.path("blocks"));
                var card = ext.path("blocks").path("decision_card");
                var kept = new TreeMap<String, String>();
                for (JsonNode r : card.path("rows")) kept.put(r.path("question").asString(), r.path("basis").asString() + (r.has("reliability") ? "+rank" : ""));
                for (String bad : FORBIDDEN) assertFalse(card.toString().contains(bad), f.getFileName() + " " + bad);
                report.append(f.getFileName()).append(" raw=").append(result.path("decision_card").path("rows").size())
                        .append(" kept=").append(card.path("rows").size()).append(" avail=").append(ext.at("/availability/decision_card").asString())
                        .append(' ').append(kept).append('\n');
            }
        }
        Files.writeString(Path.of(outFile), report, StandardCharsets.UTF_8);
    }
}
