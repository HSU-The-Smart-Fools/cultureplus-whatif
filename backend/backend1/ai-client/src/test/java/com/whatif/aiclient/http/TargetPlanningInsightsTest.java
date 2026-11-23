package com.whatif.aiclient.http;
import com.whatif.aiclient.model.*;
import com.whatif.scenario.model.AiOptions;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;
import static org.junit.jupiter.api.Assertions.*;

class TargetPlanningInsightsTest {
 static final tools.jackson.databind.json.JsonMapper J=tools.jackson.databind.json.JsonMapper.builder().build();
 @Test void ambiguousCityLabelIsPreservedWithoutGuessingSeoul(){var r=J.createObjectNode();var lg=r.putObject("simulation").putObject("lgu_insights");lg.putObject("signal_quality").put("level","LOW");var c=lg.putObject("catchment");c.put("same_name_district_unknown_city_pct",1.0);c.putArray("top_districts").addObject().put("district","강서구(동명 구·시도 불명)").put("share_pct",1.0);var e=PythonAiExtensions.extract(r,new AiOptions(false,null,null));assertEquals("강서구(동명 구·시도 불명)",e.at("/blocks/simulation.lgu_insights/catchment/top_districts/0/district").asString());PythonAiExtensions.validateStored(e);}
 static ObjectNode raw(){
  var r=J.createObjectNode();var b=r.putObject("best_windows");b.put("status","COMPLETED").put("objective","target").put("n_candidates",20);
  b.putObject("current").put("start_date","2027-01-02").put("value",100);
  b.putArray("top").addObject().put("start_date","2027-03-06").put("end_date","2027-03-21").put("operating_days",6).put("baseline_visitors",500).put("with_program_visitors",550).put("delta_pct",10).put("objective_value",200).put("vs_current_pct",100).put("reliability","순위 신뢰 가능");
  var d=r.putObject("duration_options");d.put("what","목표층 인원").put("goal",1000);
  d.putObject("current").put("end_date","2027-01-17").put("operating_days",6).put("visitors",100).put("daily_avg",20).put("goal_probability_pct",50.0);
  d.putArray("options").addObject().put("change_days",14).put("end_date","2027-01-31").put("operating_days",10).put("visitors",200).put("change_pct",100).put("proportional_rule_pct",66.7).put("added_days_per_day",25).put("added_days_vs_current_avg",1.25).put("goal_probability_pct",80.0);
  d.put("goal_advice","목표 1,000명: 현재 기간으로 달성 확률 50.0% → 2027-01-31까지(+14일) 운영하면 80.0%");
  return r;
 }
 @Test void targetObjectiveAndDurationArePreservedWithMeaning(){var n=PythonAiInsights.extract(raw(),"2027-01-02","2027-01-17");PythonAiInsights.validateStored(n);assertEquals("target",n.at("/blocks/best_windows/objective").asString());assertEquals("목표층 인원",n.at("/blocks/duration_options/what").asString());assertEquals(80,n.at("/blocks/duration_options/options/0/goal_probability_pct").asInt());assertFalse(n.at("/blocks/duration_options/goal_advice").asString().isEmpty());}
 @Test void probabilityAndAdviceCannotInventResults(){var r=raw();((ObjectNode)r.at("/duration_options/options/0")).put("goal_probability_pct",101);assertFalse(PythonAiInsights.extract(r,"2027-01-02","2027-01-17").path("blocks").has("duration_options"));r=raw();((ObjectNode)r.get("duration_options")).put("goal_advice","목표 1,000명: 확률 99%로 확실합니다");assertFalse(PythonAiInsights.extract(r,"2027-01-02","2027-01-17").path("blocks").has("duration_options"));}
 @Test void targetDecisionRowsAreCrossChecked(){var r=raw();var rows=r.putObject("decision_card").put("tier","A").putArray("rows");rows.addObject().put("question","언제 여는 것이 좋은가(기간)").put("answer","2027-03-06~2027-03-21가 목표층 참고값 기준 +100%").put("reliability","순위 신뢰 가능");rows.addObject().put("question","기간을 늘리거나 줄이면").put("answer",r.at("/duration_options/goal_advice").asString());var l1=PythonAiInsights.extract(r,"2027-01-02","2027-01-17");var ext=PythonAiExtensions.extract(r,new AiOptions(false,null,1000L),l1.path("blocks"),java.time.LocalDate.parse("2026-11-18"));assertEquals(2,ext.at("/blocks/decision_card/rows").size());PythonAiExtensions.validateStored(ext,l1.path("blocks"));}
 // ---- v1 (no aiOptions): segments LOW withholds the "목표층" L1 blocks; sample_quality itself is never stored
 static final String LOW=PythonAiExtensions.WITHHELD_LOW_SAMPLE;
 static ObjectNode withSegments(ObjectNode r,String q){r.putObject("segments").put("sample_quality",q).put("sample_note","PRIVATE_NOTE").putArray("top").addObject().put("segment","30대 여성").put("expected_visitor_share_pct",14.1);return r;}
 static ObjectNode total(ObjectNode r){((ObjectNode)r.get("best_windows")).put("objective","with_program");((ObjectNode)r.get("duration_options")).put("what","총 관람객");return r;}
 static ObjectNode v1(ObjectNode r){return PythonAiInsights.extract(r,"2027-01-02","2027-01-17");}
 @Test void v1LowSampleWithholdsTargetBlocks(){
  var n=v1(withSegments(raw(),"LOW"));
  for(String k:java.util.List.of("best_windows","duration_options")){assertFalse(n.get("blocks").has(k),k);assertEquals(LOW,n.at("/availability/"+k).asString(),k);}
  assertEquals("python-ai-insights.1",n.path("contract_version").asString());assertEquals("WITHHELD_CONFIDENTIAL_OR_MIXED_PROVENANCE",n.at("/availability/segments").asString());
  for(String f:java.util.List.of("sample","PRIVATE_NOTE","30대","목표층","goal_advice"))assertFalse(n.toString().contains(f),f);
  PythonAiInsights.validateStored(n);
  // earlier reason kept: a malformed target duration block stays "형식 불일치"
  var bad=withSegments(raw(),"LOW");((ObjectNode)bad.at("/duration_options/options/0")).put("goal_probability_pct",101);
  assertEquals("WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE",v1(bad).at("/availability/duration_options").asString());
  var missing=withSegments(raw(),"LOW");missing.remove("best_windows");assertEquals("NOT_RETURNED",v1(missing).at("/availability/best_windows").asString());
 }
 @Test void v1LowSampleKeepsTotalVisitorBlocks(){
  var n=v1(withSegments(total(raw()),"LOW"));assertEquals(v1(total(raw())),n);
  assertEquals("with_program",n.at("/blocks/best_windows/objective").asString());assertEquals("총 관람객",n.at("/blocks/duration_options/what").asString());assertTrue(n.at("/blocks/duration_options").has("goal_advice"));
  PythonAiInsights.validateStored(n);
 }
 @Test void v1OkSampleUnchanged(){
  var n=v1(withSegments(raw(),"OK"));assertEquals(v1(raw()),n);assertEquals("target",n.at("/blocks/best_windows/objective").asString());assertFalse(n.toString().contains("sample"));PythonAiInsights.validateStored(n);
  for(String q:java.util.List.of("low","BAD"))assertEquals(v1(raw()),v1(withSegments(raw(),q)));
 }
 @Test void v1StoredLowReasonOnlyOnAbsentTargetCapableBlocks(){
  var low=v1(withSegments(raw(),"LOW"));
  for(String k:java.util.List.of("explain","uncertainty","notices")){var t=low.deepCopy();((ObjectNode)t.get("availability")).put(k,LOW);assertThrows(RuntimeException.class,()->PythonAiInsights.validateStored(t),k);}
  var seg=low.deepCopy();((ObjectNode)seg.get("availability")).put("segments",LOW);assertThrows(RuntimeException.class,()->PythonAiInsights.validateStored(seg));
  var kept=v1(withSegments(total(raw()),"LOW"));for(String k:java.util.List.of("best_windows","duration_options")){var t=kept.deepCopy();((ObjectNode)t.get("availability")).put(k,LOW);assertThrows(RuntimeException.class,()->PythonAiInsights.validateStored(t),k);} // total-visitor block present
  var stored=low.deepCopy();((ObjectNode)stored).put("sample_quality","LOW");assertThrows(RuntimeException.class,()->PythonAiInsights.validateStored(stored));
 }
}
