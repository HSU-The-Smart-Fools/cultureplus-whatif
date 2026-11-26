package com.whatif.aiclient.http;
import com.whatif.aiclient.model.*;
import com.whatif.aiclient.OfficialContractSample;
import com.whatif.aiclient.dto.AiDtos;
import org.junit.jupiter.api.*;
import tools.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.*;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;
import static com.whatif.aiclient.OfficialContractSample.*;
class PythonAiInsightsTest {
    static ObjectNode source(){
        var r=(ObjectNode)PythonSimulateClientTest.response().get("result");
        for(var w:r.at("/simulation/weekly"))((ObjectNode)w).put("delta_pct",10);
        var explain=r.putObject("explain");explain.put("status","COMPLETED");explain.put("baseline",300);explain.put("with_program",330);
        explain.putArray("drivers").addObject().put("driver","방학").put("visitors",10).put("pct_of_baseline",3.3);
        var u=((ObjectNode)r.get("simulation")).putObject("uncertainty");u.putArray("baseline_80").add(200).add(400);u.putArray("with_program_80").add(210).add(440);
        u.putObject("calibration").put("nominal",0.8).put("level","SeMA_14d").put("method","split-conformal, 기간 길이별 log(실측/예측) 분위수 (v2)");
        return r;
    }
    @Test void preservesCoreAndSeparatesReferenceInterval(){
        var r=source();var core=PythonSyncCompatibility.reported(expected(),r);var p=PythonAiInsights.attach(expected(),r,core);
        assertEquals(core,PythonAiInsights.core(p));PythonSyncCompatibility.validate(expected(),p,List.of(support()));
        var i=OfficialContractSample.JSON.valueToTree(p.get(PythonAiInsights.INTERNAL_KEY));PythonAiInsights.validateStored(i);
        assertEquals(210,i.at("/blocks/uncertainty/with_program_80/0").asInt());assertTrue(OfficialContractSample.JSON.valueToTree(p).get("prediction_interval").isNull());
        assertFalse(i.get("independently_verified").asBoolean());assertFalse(i.get("schedule_interval_validated").asBoolean());
    }
    // v5.1: 흥행 잠재력 참고 코드는 code·level 만 공개(AI message 는 넘기지 않음), 모르는 코드는 지금처럼 블록 보류
    @Test void blockbusterPotentialCodeIsPublishedWithoutMessage(){
        var r=source();var c=r.putObject("checks");c.put("status","COMPLETED");c.putArray("items").addObject().put("level","INFO").put("code","BLOCKBUSTER_POTENTIAL").put("message","PRIVATE_SENTINEL 흥행 잠재력 높음");
        var i=PythonAiInsights.extract(r,"2026-11-16","2026-11-29");PythonAiInsights.validateStored(i);
        assertEquals("BLOCKBUSTER_POTENTIAL",i.at("/blocks/checks/items/0/code").asString());assertEquals("INFO",i.at("/blocks/checks/items/0/level").asString());assertFalse(i.toString().contains("PRIVATE_SENTINEL"));
        var u=source();var c2=u.putObject("checks");c2.put("status","COMPLETED");c2.putArray("items").addObject().put("level","INFO").put("code","UNKNOWN_FUTURE_CODE");
        assertFalse(PythonAiInsights.extract(u,"2026-11-16","2026-11-29").get("blocks").has("checks"));
    }
    @Test void blockbusterScenarioNumbersArePublishedAndRangeChecked(){
        var r=source();var c=r.putObject("checks");c.put("status","COMPLETED");
        c.putArray("items").addObject().put("level","INFO").put("code","BLOCKBUSTER_POTENTIAL").put("message","PRIVATE_SENTINEL").put("scenario_participants",229260).put("scenario_multiplier",2.55);
        var i=PythonAiInsights.extract(r,"2026-11-16","2026-11-29");PythonAiInsights.validateStored(i);
        assertEquals(229260,i.at("/blocks/checks/items/0/scenario_participants").asLong());assertEquals(2.55,i.at("/blocks/checks/items/0/scenario_multiplier").asDouble());
        assertFalse(i.toString().contains("PRIVATE_SENTINEL"));
        for(var bad:List.of(new Object[]{229260,9.0},new Object[]{-10,2.55},new Object[]{12.5,2.55})){
            var u=source();var c2=u.putObject("checks");c2.put("status","COMPLETED");var it=c2.putArray("items").addObject().put("level","INFO").put("code","BLOCKBUSTER_POTENTIAL");
            if(bad[0] instanceof Integer n)it.put("scenario_participants",n);else it.put("scenario_participants",(Double)bad[0]);it.put("scenario_multiplier",(Double)bad[1]);
            assertFalse(PythonAiInsights.extract(u,"2026-11-16","2026-11-29").get("blocks").has("checks"));
        }
        var o=source();var c3=o.putObject("checks");c3.put("status","COMPLETED");c3.putArray("items").addObject().put("level","INFO").put("code","CROWDING").put("scenario_participants",100).put("scenario_multiplier",2.0);
        assertFalse(PythonAiInsights.extract(o,"2026-11-16","2026-11-29").toString().contains("scenario"));
    }
    @Test void optionalBlocksMissingOrNullDoNotFailPrediction(){
        var r=OfficialContractSample.JSON.createObjectNode();r.putNull("explain");var i=PythonAiInsights.extract(r,"2026-11-16","2026-11-29");
        PythonAiInsights.validateStored(i);assertTrue(i.get("blocks").isEmpty());assertEquals("NOT_RETURNED",i.at("/availability/uncertainty").asString());
    }
    @Test void stripsConfidentialAndUnknownLeavesEvenInsideAllowedBlocks(){
        var r=source();r.putObject("segments").put("secret","PRIVATE_SENTINEL");r.putObject("decision_card").put("lg","PRIVATE_SENTINEL");
        ((ObjectNode)r.get("simulation")).putObject("lgu_insights").put("secret","PRIVATE_SENTINEL");
        ((ObjectNode)r.get("explain")).put("model_path","PRIVATE_SENTINEL");((ObjectNode)r.get("explain")).put("note","PRIVATE_SENTINEL");
        ((ObjectNode)r.at("/explain/drivers/0")).put("lg_share",12345);
        var i=PythonAiInsights.extract(r,"2026-11-16","2026-11-29");assertFalse(i.toString().contains("PRIVATE_SENTINEL"));assertFalse(i.toString().contains("12345"));PythonAiInsights.validateStored(i);
    }
    @TestFactory Stream<DynamicTest> malformedOptionalBlocksAreWithheld(){return Stream.of("shape","date","range","scope","label","nominal").map(k->DynamicTest.dynamicTest(k,()->{
        var r=source();switch(k){
            case "shape"->r.put("explain",42);
            case "date"->{var d=r.putObject("duration_options");d.put("what","총 관람객");d.putObject("current").put("end_date","bad");}
            case "range"->((ObjectNode)r.at("/simulation/uncertainty")).putArray("baseline_80").add(400).add(200);
            case "scope"->((ObjectNode)r.at("/simulation/uncertainty/calibration")).put("method","unreviewed daily interval");
            case "label"->((ObjectNode)r.at("/explain/drivers/0")).put("driver","PRIVATE_SENTINEL");
            case "nominal"->((ObjectNode)r.at("/simulation/uncertainty/calibration")).put("nominal",0.95);
        }
        var i=PythonAiInsights.extract(r,"2026-11-16","2026-11-29");PythonAiInsights.validateStored(i);
        assertTrue(i.get("availability").toString().contains("WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE"));assertFalse(i.toString().contains("PRIVATE_SENTINEL"));
    }));}
    @TestFactory Stream<DynamicTest> persistedInsightTamperingIsRejected(){return Stream.of("extra","claim","private","period","scope").map(k->DynamicTest.dynamicTest(k,()->{
        var i=PythonAiInsights.extract(source(),"2026-11-16","2026-11-29");switch(k){
            case "extra"->i.put("raw_json","secret");case "claim"->i.put("independently_verified",true);
            case "private"->((ObjectNode)i.get("blocks")).putObject("segments").put("value",1);
            case "period"->i.put("requested_end_date","2020-01-01");
            case "scope"->((ObjectNode)i.at("/blocks/uncertainty")).put("scope","DAILY");
        }assertThrows(RuntimeException.class,()->PythonAiInsights.validateStored(i));
    }));}
    @Test void dateNoticesAreForwardedButPrivateFreeTextIsNot(){
        var r=source();r.putArray("notices").add("지정 휴관일: 2026-12-12");var i=PythonAiInsights.extract(r,"2026-12-07","2026-12-20");PythonAiInsights.validateStored(i);assertEquals("지정 휴관일: 2026-12-12",i.at("/blocks/notices/0").asString());
        r.putArray("notices").add("private@example.com PRIVATE_SENTINEL");i=PythonAiInsights.extract(r,"2026-12-07","2026-12-20");assertFalse(i.get("blocks").has("notices"));assertEquals("WITHHELD_UNREVIEWED_FREE_TEXT",i.at("/availability/notices").asString());PythonAiInsights.validateStored(i);
    }
    @Test void referenceStringsAreAllowlistedNotUnrestrictedProse(){
        var r=source();var d=r.putObject("duration_options");d.put("what","총 관람객");d.putObject("current").put("end_date","2026-12-20").put("operating_days",12).put("visitors",120).put("daily_avg",10);
        var row=d.putArray("options").addObject();row.put("end_date","2027-01-03");for(String key:List.of("change_days","operating_days","visitors","change_pct","proportional_rule_pct","added_days_per_day","added_days_vs_current_avg"))row.put(key,10);
        row.put("reliability","우세 가능성(검증 적중 83%)");row.put("reading","늘어나는 기간이 현재 평균보다 붐빔 → 연장 효율 좋음 (하루 1,000명 vs 현재 평균 900명)");
        var i=PythonAiInsights.extract(r,"2026-12-07","2026-12-20");assertTrue(i.at("/blocks/duration_options/options/0").has("reading"));PythonAiInsights.validateStored(i);
        row.put("reading","PRIVATE_SENTINEL");i=PythonAiInsights.extract(r,"2026-12-07","2026-12-20");assertFalse(i.get("blocks").has("duration_options"));
    }
    @Test void actualHttpTransportOptInReturnsOnlySanitizedProjection(){
        try(var server=new FakeAiServer()){
            var root=PythonSimulateClientTest.response();root.set("result",source());server.handler=q->FakeAiServer.Reply.json(200,root.toString());
            var client=new PythonSimulateClient(new AiClientSettings(server.baseUrl(),"test",Duration.ofSeconds(1),Duration.ofSeconds(2),Duration.ofSeconds(1)),
                q->new AiDtos.ValidateResponse(true,true,expected().dataSnapshotId(),expected().modelVersion(),List.of(),List.of(),List.of(),List.of(),q.dataMode()),
                (e,p)->PythonSyncCompatibility.validate(e,p,List.of(support())),true,true);
            var p=client.simulate(expected(),"INSIGHTS_TEST",Duration.ofSeconds(2));assertEquals(PythonAiInsights.PUBLIC_VERSION,client.outputContract());assertTrue(p.containsKey(PythonAiInsights.INTERNAL_KEY));assertEquals(1,server.calls());
        }catch(java.io.IOException e){throw new RuntimeException(e);}
    }
}
