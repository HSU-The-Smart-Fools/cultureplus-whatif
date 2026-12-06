package com.whatif.aiclient.http;
import com.whatif.aiclient.model.*;
import com.whatif.aiclient.api.ExpectedRun;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.scenario.model.*;
import com.whatif.aiclient.OfficialContractSample;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class PythonExtensionsTest {
 static final tools.jackson.databind.json.JsonMapper JSON=OfficialContractSample.JSON;
 static ExpectedRun expected(){var e=OfficialContractSample.expected();var s=e.scenario();return new ExpectedRun(e.simulationId(),e.aiJobId(),e.forecastOrigin(),e.dataMode(),e.modelVersion(),e.dataSnapshotId(),e.fallbackModelVersions(),new NormalizedScenario(s.programName(),s.eventType(),s.description(),s.facilityId(),s.startDate(),s.endDate(),s.operatingSchedule(),s.fee(),s.indoorOutdoor(),s.targetAudience(),s.confirmedAttributes(),new AiOptions(true,4,null)));}
 static ObjectNode interview(boolean meaningful){var iv=JSON.createObjectNode().put("status","COMPLETED").put("meaningful",meaningful).put("provider",meaningful?"local:synthetic-test":"mock:mock").put("n_personas",4);iv.putObject("summary").put("interest_mean",3);var rows=iv.putArray("answers");for(int i=0;i<4;i++)rows.addObject().put("interest",3).put("intent","잘 모르겠다").put("comment","합성 응답입니다").put("id","PRIVATE_SENTINEL").put("weight",999);return iv;}
 @Test void mockNeverBecomesARealInterview(){var raw=JSON.createObjectNode();raw.set("interview",interview(false));var ext=PythonAiExtensions.extract(raw,new AiOptions(true,4,null));assertEquals("UNAVAILABLE",ext.at("/blocks/interview/status").asString());assertEquals("MOCK_PROVIDER",ext.at("/blocks/interview/reason_code").asString());assertEquals(0,ext.at("/blocks/interview/answers").size());PythonAiExtensions.validateStored(ext);}
 @Test void localSyntheticContractProjectsOnlyReviewedAnswers(){var raw=JSON.createObjectNode();raw.set("interview",interview(true));var ext=PythonAiExtensions.extract(raw,new AiOptions(true,4,null));assertEquals("COMPLETED",ext.at("/blocks/interview/status").asString());assertFalse(ext.toString().contains("PRIVATE_SENTINEL"));assertFalse(ext.toString().contains("weight"));PythonAiExtensions.validateStored(ext);((ObjectNode)ext.at("/blocks/interview/answers/0")).put("private_weight",1);assertThrows(RuntimeException.class,()->PythonAiExtensions.validateStored(ext));}
 // v5.1: Python interview generated through OpenAI (first-processed data approved for external LLMs) has no data_basis label;
 // the backend minimal-info OpenAI mode still must carry its exact label, and only the approved models/providers pass.
 @Test void pythonOpenAiInterviewWithoutBasisIsPublished(){var raw=JSON.createObjectNode();var iv=interview(true);iv.put("provider","openai:gpt-6-luna");raw.set("interview",iv);var ext=PythonAiExtensions.extract(raw,new AiOptions(true,4,null));assertEquals("COMPLETED",ext.at("/blocks/interview/status").asString());assertEquals("openai:gpt-6-luna",ext.at("/blocks/interview/provider").asString());assertFalse(ext.at("/blocks/interview").has("data_basis"));assertEquals("PROVIDED_ALLOWLISTED_FIELDS_ONLY",ext.at("/availability/interview").asString());PythonAiExtensions.validateStored(ext);}
 @Test void openAiInterviewLabelAndModelStayChecked(){
  var ok=interview(true);ok.put("provider","openai:gpt-6-luna").put("data_basis","SYNTHETIC_PERSONAS_MINIMAL_PROGRAM");var r1=JSON.createObjectNode();r1.set("interview",ok);var e1=PythonAiExtensions.extract(r1,new AiOptions(true,4,null));assertEquals("SYNTHETIC_PERSONAS_MINIMAL_PROGRAM",e1.at("/blocks/interview/data_basis").asString());PythonAiExtensions.validateStored(e1);
  for(String[] bad:new String[][]{{"openai:gpt-6-luna","LG_RAW"},{"openai:gpt-4o-mini",null},{"unknown:model-x",null}}  /* 채택안(2026-11-27): gemini:gemini-* 는 허용으로 바뀜 */){var iv=interview(true);iv.put("provider",bad[0]);if(bad[1]!=null)iv.put("data_basis",bad[1]);var raw=JSON.createObjectNode();raw.set("interview",iv);var ext=PythonAiExtensions.extract(raw,new AiOptions(true,4,null));assertFalse(ext.get("blocks").has("interview"),bad[0]);assertEquals("WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE",ext.at("/availability/interview").asString());}
 }
 @Test void privateTextAndMalformedOptionalValuesAreWithheld(){var raw=JSON.createObjectNode();var iv=interview(true);((ObjectNode)iv.at("/answers/0")).put("comment","user@example.com");raw.set("interview",iv);var ext=PythonAiExtensions.extract(raw,new AiOptions(true,4,null));assertFalse(ext.get("blocks").has("interview"));PythonAiExtensions.validateStored(ext);}
 @Test void panelCountMismatchAndStoredRequestTamperingAreRejected(){var raw=JSON.createObjectNode();raw.set("interview",interview(true));var withheld=PythonAiExtensions.extract(raw,new AiOptions(true,8,null));assertFalse(withheld.get("blocks").has("interview"));var ext=PythonAiExtensions.extract(raw,new AiOptions(true,4,null));((ObjectNode)ext.get("request")).put("n_personas",8);assertThrows(RuntimeException.class,()->PythonAiExtensions.validateStored(ext));}
 @Test void goalIsReportedNotRecalculated(){var raw=JSON.createObjectNode();raw.putObject("goal_probability").put("goal",30000).put("what","총 관람객").put("predicted",120).put("probability_pct",7).put("reading","달성 어려움").put("validation","PRIVATE_RAW_CLAIM");var ext=PythonAiExtensions.extract(raw,new AiOptions(false,null,30000L));assertEquals(7,ext.at("/blocks/goal_probability/probability_pct").asInt());assertFalse(ext.toString().contains("PRIVATE_RAW_CLAIM"));PythonAiExtensions.validateStored(ext);}
 @Test void noOptionsMeansLegacyContractUnchanged(){var ex=OfficialContractSample.expected();var prediction=PythonAiInsights.attach(ex,JSON.createObjectNode(),Map.of());var stored=JSON.valueToTree(prediction.get(PythonAiInsights.INTERNAL_KEY));assertEquals(PythonAiInsights.VERSION,stored.path("contract_version").asString());PythonAiInsights.validateStored(stored);}
 @Test void lgProjectionContainsOnlyCoarseMunicipalShares(){
  var raw=JSON.createObjectNode();var lg=raw.putObject("simulation").putObject("lgu_insights");lg.put("lg_id","PRIVATE_SENTINEL");lg.putObject("catchment").putArray("top_districts").addObject().put("district","고양시").put("code","PRIVATE_CODE").put("share_pct",12.3);
  var ext=PythonAiExtensions.extract(raw,new AiOptions(false,null,null));assertEquals("고양시",ext.at("/blocks/simulation.lgu_insights/catchment/top_districts/0/district").asString());assertFalse(ext.toString().contains("PRIVATE_"));PythonAiExtensions.validateStored(ext);
 }
 @Test void coreAlwaysDisablesInterviewAndGoalUsesPythonGrammar(){var ex=expected();var body=PythonSimulateMapper.request(ex.scenario());assertEquals(false,body.get("interview"));assertFalse(body.containsKey("n_personas"));}
 @Test void optionalFailureAndTimeoutDoNotLoseCore()throws Exception{
  try(var core=new FakeAiServer();var secondary=new FakeAiServer()){
   core.handler=r->{var raw=PythonSimulateClientTest.response();for(var w:raw.at("/result/simulation/weekly"))((ObjectNode)w).put("delta_pct",10.0);return FakeAiServer.Reply.json(200,raw.toString());};secondary.handler=r->FakeAiServer.Reply.delayed(200,"{}",1500);
   var ex=expected();var client=new PythonSimulateClient(new AiClientSettings(core.baseUrl(),"test",Duration.ofMillis(100),Duration.ofSeconds(1),Duration.ofSeconds(1)),r->new AiDtos.ValidateResponse(true,true,ex.dataSnapshotId(),ex.modelVersion(),List.of(),List.of(),List.of(),List.of(),r.dataMode()),(e,p)->{},true,true).withInterviews(new PythonInterviewGateway(secondary.baseUrl(),core.baseUrl(),Duration.ofMillis(500)));
   var p=client.simulate(ex,"test",Duration.ofSeconds(2));var ai=JSON.valueToTree(p.get(PythonAiInsights.INTERNAL_KEY));assertEquals("INTERVIEW_TIMEOUT",ai.at("/extensions/blocks/interview/reason_code").asString());PythonAiInsights.validateStored(ai);assertTrue(p.containsKey("period_reported"));assertEquals(false,JSON.readTree(core.last().body()).get("interview").asBoolean());assertTrue(JSON.readTree(secondary.last().body()).get("interview").asBoolean());
   // A timeout is scoped to that request: the next request dispatches the interview again (no permanent fence).
   var again=JSON.valueToTree(client.simulate(ex,"again",Duration.ofSeconds(2)).get(PythonAiInsights.INTERNAL_KEY));assertEquals("INTERVIEW_TIMEOUT",again.at("/extensions/blocks/interview/reason_code").asString());assertEquals(2,secondary.calls());assertEquals(2,core.calls());
  }
 }
 // 2026-11-29: the interview process answers POST /interview with plan + interview only (no prediction work duplicated)
 @Test void interviewOnlyEndpointNeedsNoPrediction()throws Exception{
  try(var core=new FakeAiServer();var secondary=new FakeAiServer()){
   core.handler=r->{var raw=PythonSimulateClientTest.response();for(var w:raw.at("/result/simulation/weekly"))((ObjectNode)w).put("delta_pct",10.0);return FakeAiServer.Reply.json(200,raw.toString());};
   var only=PythonSimulateClientTest.response();var res=(ObjectNode)only.get("result");res.remove("simulation");res.remove("program_attendance");res.set("interview",interview(true));
   secondary.handler=r->"/interview".equals(r.rawPath())?FakeAiServer.Reply.json(200,only.toString()):FakeAiServer.Reply.json(500,"");
   var ex=expected();var client=new PythonSimulateClient(new AiClientSettings(core.baseUrl(),"test",Duration.ofMillis(100),Duration.ofSeconds(1),Duration.ofSeconds(1)),r->new AiDtos.ValidateResponse(true,true,ex.dataSnapshotId(),ex.modelVersion(),List.of(),List.of(),List.of(),List.of(),r.dataMode()),(e,p)->{},true,true).withInterviews(new PythonInterviewGateway(secondary.baseUrl(),core.baseUrl(),Duration.ofSeconds(1)));
   var ai=JSON.valueToTree(client.simulate(ex,"interview-only",Duration.ofSeconds(3)).get(PythonAiInsights.INTERNAL_KEY));
   assertEquals("COMPLETED",ai.at("/extensions/blocks/interview/status").asString(),ai.at("/extensions/blocks/interview").toString());PythonAiInsights.validateStored(ai);
   assertEquals(1,secondary.calls());assertEquals("/interview",secondary.last().rawPath());assertTrue(JSON.readTree(secondary.last().body()).get("interview").asBoolean());
  }
 }
 // an older Python without /interview answers 404: the gateway falls back to the legacy /simulate in the same budget
 @Test void interviewFallsBackToSimulateOn404()throws Exception{
  try(var core=new FakeAiServer();var secondary=new FakeAiServer()){
   core.handler=r->{var raw=PythonSimulateClientTest.response();for(var w:raw.at("/result/simulation/weekly"))((ObjectNode)w).put("delta_pct",10.0);return FakeAiServer.Reply.json(200,raw.toString());};
   var full=PythonSimulateClientTest.response();for(var w:full.at("/result/simulation/weekly"))((ObjectNode)w).put("delta_pct",10.0);((ObjectNode)full.get("result")).set("interview",interview(true));
   secondary.handler=r->"/interview".equals(r.rawPath())?FakeAiServer.Reply.json(404,"{}"):FakeAiServer.Reply.json(200,full.toString());
   var ex=expected();var client=new PythonSimulateClient(new AiClientSettings(core.baseUrl(),"test",Duration.ofMillis(100),Duration.ofSeconds(1),Duration.ofSeconds(1)),r->new AiDtos.ValidateResponse(true,true,ex.dataSnapshotId(),ex.modelVersion(),List.of(),List.of(),List.of(),List.of(),r.dataMode()),(e,p)->{},true,true).withInterviews(new PythonInterviewGateway(secondary.baseUrl(),core.baseUrl(),Duration.ofSeconds(1)));
   var ai=JSON.valueToTree(client.simulate(ex,"legacy",Duration.ofSeconds(3)).get(PythonAiInsights.INTERNAL_KEY));
   assertEquals("COMPLETED",ai.at("/extensions/blocks/interview/status").asString(),ai.at("/extensions/blocks/interview").toString());
   assertEquals(2,secondary.calls());assertEquals("/simulate",secondary.last().rawPath());
  }
 }
 @Test void interviewRecoversAfterTimeout()throws Exception{
  try(var core=new FakeAiServer();var secondary=new FakeAiServer()){
   core.handler=r->{var raw=PythonSimulateClientTest.response();for(var w:raw.at("/result/simulation/weekly"))((ObjectNode)w).put("delta_pct",10.0);return FakeAiServer.Reply.json(200,raw.toString());};secondary.handler=r->FakeAiServer.Reply.delayed(200,"{}",1500);
   var ex=expected();var client=new PythonSimulateClient(new AiClientSettings(core.baseUrl(),"test",Duration.ofMillis(100),Duration.ofSeconds(1),Duration.ofSeconds(1)),r->new AiDtos.ValidateResponse(true,true,ex.dataSnapshotId(),ex.modelVersion(),List.of(),List.of(),List.of(),List.of(),r.dataMode()),(e,p)->{},true,true).withInterviews(new PythonInterviewGateway(secondary.baseUrl(),core.baseUrl(),Duration.ofMillis(500)));
   var first=JSON.valueToTree(client.simulate(ex,"timeout",Duration.ofSeconds(2)).get(PythonAiInsights.INTERNAL_KEY));assertEquals("INTERVIEW_TIMEOUT",first.at("/extensions/blocks/interview/reason_code").asString());
   var healthy=PythonSimulateClientTest.response();for(var w:healthy.at("/result/simulation/weekly"))((ObjectNode)w).put("delta_pct",10.0);((ObjectNode)healthy.get("result")).set("interview",interview(true));secondary.handler=r->FakeAiServer.Reply.json(200,healthy.toString());
   var second=JSON.valueToTree(client.simulate(ex,"recovered",Duration.ofSeconds(2)).get(PythonAiInsights.INTERNAL_KEY));assertEquals("COMPLETED",second.at("/extensions/blocks/interview/status").asString(),second.at("/extensions/blocks/interview").toString());PythonAiInsights.validateStored(second);assertEquals(2,secondary.calls());
  }
 }
 @Test void sameEndpointAndExternalEndpointAreRejected(){assertThrows(IllegalArgumentException.class,()->new PythonInterviewGateway(java.net.URI.create("http://127.0.0.1:8000"),java.net.URI.create("http://127.0.0.1:8000"),Duration.ofSeconds(1)));assertThrows(IllegalArgumentException.class,()->new PythonInterviewGateway(java.net.URI.create("https://example.com"),java.net.URI.create("http://127.0.0.1:8000"),Duration.ofSeconds(1)));}
 // External-LLM interviews rerun the full Python pipeline (24~31s measured locally); the budget cap follows the OpenAI gateway (<=120s).
 @Test void interviewBudgetUpTo120sAccepted(){var core=java.net.URI.create("http://127.0.0.1:8000");var iv=java.net.URI.create("http://127.0.0.1:8001");
  assertTrue(new PythonInterviewGateway(iv,core,Duration.ofSeconds(75)).configured());assertTrue(new PythonInterviewGateway(iv,core,Duration.ofSeconds(120)).configured());
  assertThrows(IllegalArgumentException.class,()->new PythonInterviewGateway(iv,core,Duration.ofSeconds(121)));assertThrows(IllegalArgumentException.class,()->new PythonInterviewGateway(iv,core,Duration.ZERO));}
 static final String LOW_NOTE="이 시설·기간은 LG 성·연령 표본이 작아 구성비가 소수 인원에 좌우될 수 있습니다. 참고용으로만 보세요.";
 static ObjectNode segments(String quality,String note){var raw=JSON.createObjectNode();var seg=raw.putObject("segments");seg.put("sample_quality",quality);if(note!=null)seg.put("sample_note",note);else seg.putNull("sample_note");seg.put("method","PRIVATE_METHOD");for(String k:List.of("top","all"))seg.putArray(k).addObject().put("segment","30대 여성").put("expected_visitor_share_pct",21.4).put("lg_presence_share_pct",18.0);return raw;}
 static ObjectNode segExt(ObjectNode raw){return PythonAiExtensions.extract(raw,new AiOptions(false,null,null));}
 // v5.1: segments 행의 같은 시설 1년 평균 대비 %p(선택 필드) — 있으면 범위 검사 후 공개, 없으면 지금과 같음
 @Test void segmentYearDifferenceIsOptionalAndRangeChecked(){
  var raw=segments("OK",null);for(var r:raw.at("/segments/all"))((ObjectNode)r).put("vs_facility_year_pp",-3.2);for(var r:raw.at("/segments/top"))((ObjectNode)r).put("vs_facility_year_pp",-3.2);
  var ext=segExt(raw);assertEquals(-3.2,ext.at("/blocks/segments/all/0/vs_facility_year_pp").asDouble(),1e-9);PythonAiExtensions.validateStored(ext);
  assertFalse(segExt(segments("OK",null)).at("/blocks/segments/all/0").has("vs_facility_year_pp"));
  var bad=segments("OK",null);((ObjectNode)bad.at("/segments/all/0")).put("vs_facility_year_pp",150);assertFalse(segExt(bad).get("blocks").has("segments"));
 }
 static final String WHO="누가 올까 / 목표층 규모";
 /** Same result: valid target_audience + segments(quality) + a decision card whose "누가 올까" row cross-checks against both. */
 static ObjectNode lgResult(String quality){
  var raw=segments(quality,"LOW".equals(quality)?LOW_NOTE:null);var top=(tools.jackson.databind.node.ArrayNode)raw.at("/segments/top");top.removeAll();top.addObject().put("segment","30대 여성").put("expected_visitor_share_pct",14.1).put("lg_presence_share_pct",13.0);top.addObject().put("segment","40대 여성").put("expected_visitor_share_pct",12.0).put("lg_presence_share_pct",11.0);
  var ta=raw.putObject("simulation").putObject("target_audience");ta.put("label","30대 여성").put("share_pct",22.5).put("baseline",380).put("with_program",410);ta.putObject("visitor_weighted").put("share_pct",22.5).put("baseline",380).put("with_program",410);
  var card=raw.putObject("decision_card");card.put("tier","A");var rows=card.putArray("rows");
  rows.addObject().put("question","어느 요일에 힘을 줄까(주중/주말)").put("answer","평일을 하루 더 쉰다면 화요일 손실이 가장 작음(하루 약 71명)");
  rows.addObject().put("question",WHO).put("answer","목표층 약 410명(비중 22.5%) · 가장 많이 올 층: 30대 여성(14.1%), 40대 여성(12.0%)").put("reliability","낮음(이 기간 LG 성·연령 표본이 작아 구성비는 참고용)");
  return raw;}
 static ObjectNode l1(){var b=JSON.createObjectNode();b.putObject("weekday_contribution").put("least_loss_weekday","화").put("least_loss_per_closure_day",71);return b;}
 static final java.time.LocalDate REF=java.time.LocalDate.of(2026,11,16);
 @Test void lowSampleSegmentsAreWithheldWithDedicatedReason(){
  var ext=segExt(segments("LOW",LOW_NOTE));
  assertFalse(ext.get("blocks").has("segments"));assertEquals(PythonAiExtensions.WITHHELD_LOW_SAMPLE,ext.at("/availability/segments").asString());
  assertFalse(ext.toString().contains("sample_note"));assertFalse(ext.toString().contains(LOW_NOTE));assertFalse(ext.toString().contains("30대 여성"));assertFalse(ext.toString().contains("PRIVATE_METHOD"));
  PythonAiExtensions.validateStored(ext);
  // LOW wins over any other shape problem: still the low-sample reason, never published
  var broken=segments("LOW",null);((ObjectNode)broken.get("segments")).put("top","x");assertEquals(PythonAiExtensions.WITHHELD_LOW_SAMPLE,segExt(broken).at("/availability/segments").asString());
 }
 @Test void lowSampleAlsoWithholdsTargetAudienceAndWhoRow(){
  var ext=PythonAiExtensions.extract(lgResult("LOW"),new AiOptions(false,null,null),l1(),REF);
  assertFalse(ext.get("blocks").has("segments"));assertFalse(ext.get("blocks").has("simulation.target_audience"));
  assertEquals(PythonAiExtensions.WITHHELD_LOW_SAMPLE,ext.at("/availability/segments").asString());assertEquals(PythonAiExtensions.WITHHELD_LOW_SAMPLE,ext.at("/availability/simulation.target_audience").asString());
  assertEquals("PROVIDED_ALLOWLISTED_FIELDS_ONLY",ext.at("/availability/decision_card").asString()); // simulator-only row stays
  assertEquals(1,ext.at("/blocks/decision_card/rows").size());assertFalse(ext.toString().contains(WHO));assertFalse(ext.toString().contains("%)"));assertFalse(ext.toString().contains(LOW_NOTE));assertFalse(ext.toString().contains("sample_note"));
  PythonAiExtensions.validateStored(ext,l1());
  // a stored result cannot re-add the target audience or the who-row while segments says LOW
  var ta=ext.deepCopy();((ObjectNode)ta.get("blocks")).set("simulation.target_audience",PythonAiExtensions.extract(lgResult("OK"),new AiOptions(false,null,null)).at("/blocks/simulation.target_audience"));((ObjectNode)ta.get("availability")).put("simulation.target_audience","PROVIDED_ALLOWLISTED_FIELDS_ONLY");
  assertThrows(RuntimeException.class,()->PythonAiExtensions.validateStored(ta,l1()));
  var reason=ext.deepCopy();((ObjectNode)reason.get("availability")).put("segments","WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE");assertThrows(RuntimeException.class,()->PythonAiExtensions.validateStored(reason,l1())); // target_audience LOW without segments LOW
  var other=ext.deepCopy();((ObjectNode)other.get("availability")).put("simulation.lgu_insights",PythonAiExtensions.WITHHELD_LOW_SAMPLE);assertThrows(RuntimeException.class,()->PythonAiExtensions.validateStored(other,l1()));
 }
 @Test void okSampleKeepsTargetAudienceAndWhoRow(){
  var ext=PythonAiExtensions.extract(lgResult("OK"),new AiOptions(false,null,null),l1(),REF);
  assertEquals("OK",ext.at("/blocks/segments/sample_quality").asString());assertEquals(410,ext.at("/blocks/simulation.target_audience/visitor_weighted/with_program").asInt());
  assertEquals(2,ext.at("/blocks/decision_card/rows").size());assertEquals(WHO,ext.at("/blocks/decision_card/rows/1/question").asString());
  PythonAiExtensions.validateStored(ext,l1());
 }
 @Test void okSegmentsDropNote(){var okWithNote=segExt(segments("OK",LOW_NOTE));assertEquals("OK",okWithNote.at("/blocks/segments/sample_quality").asString());assertFalse(okWithNote.at("/blocks/segments").has("sample_note"));PythonAiExtensions.validateStored(okWithNote);}
 @Test void unknownSampleQualityStillWithholdsSegments(){
  for(String q:List.of("BAD","low")){var ext=segExt(segments(q,null));assertFalse(ext.get("blocks").has("segments"));assertEquals("WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE",ext.at("/availability/segments").asString());PythonAiExtensions.validateStored(ext);}
  var nonString=segments("OK",null);((ObjectNode)nonString.get("segments")).put("sample_quality",1);assertEquals("WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE",segExt(nonString).at("/availability/segments").asString());
 }
 @Test void storedNoteOrLowQualityOnSegmentsIsRejected(){
  var ext=segExt(segments("OK",null));((ObjectNode)ext.at("/blocks/segments")).put("sample_note",LOW_NOTE);assertThrows(RuntimeException.class,()->PythonAiExtensions.validateStored(ext));
  var low=segExt(segments("OK",null));((ObjectNode)low.at("/blocks/segments")).put("sample_quality","LOW");assertThrows(RuntimeException.class,()->PythonAiExtensions.validateStored(low));
 }
 // ---- LOW sample: "목표층" values built on the same LG sex/age sample (L1 best_windows/duration_options, L2 goal_probability/recommended_plan)
 static final java.time.LocalDate PLAN_REF=java.time.LocalDate.of(2026,11,18);
 static ObjectNode planResult(String quality,boolean target){
  var r=TargetPlanningInsightsTest.raw();var lg=lgResult(quality);r.set("segments",lg.get("segments"));r.set("simulation",lg.get("simulation"));
  String what=target?"목표층 인원":"총 관람객";
  if(!target){((ObjectNode)r.get("best_windows")).put("objective","with_program");((ObjectNode)r.get("duration_options")).put("what",what);}
  r.putObject("goal_probability").put("goal",1000).put("what",what).put("predicted",900).put("probability_pct",50).put("reading","반반");
  var p=r.putObject("recommended_plan");p.put("status","COMPLETED").put("tier","A").put("adopted_changes",0).put("verdict","현재안 유지 권장(검증 기준을 넘는 개선 없음)");
  p.putObject("recommended_plan").put("start_date","2027-01-02").put("end_date","2027-01-17").put("operating_days",6);
  var res=p.putObject("result");for(String side:List.of("current","recommended"))res.putObject(side).put("visitors",100).put("operating_days",6).put("target_visitors",30).put("goal_probability_pct",50.0);res.put("visitors_change_pct",0.0).put("target_change_pct",0.0);
  var rows=r.putObject("decision_card").put("tier","A").putArray("rows");
  rows.addObject().put("question","언제 여는 것이 좋은가(기간)").put("answer","2027-03-06~2027-03-21가 "+(target?"목표층 참고값":"총 예상 관람객")+" 기준 +100%").put("reliability","순위 신뢰 가능");
  rows.addObject().put("question","목표 인원을 달성할 수 있나").put("answer",what+" 1,000명 목표 → 달성 확률 약 50% (반반, 예측 900명)");
  rows.addObject().put("question","기간을 늘리거나 줄이면").put("answer",r.at("/duration_options/goal_advice").asString());
  rows.add(lg.at("/decision_card/rows/1"));
  return r;}
 /** Same steps as PythonAiInsights.attach. */
 static ObjectNode insight(ObjectNode raw){var n=PythonAiInsights.extract(raw,"2027-01-02","2027-01-17");n.put("contract_version","python-ai-insights.2");n.set("extensions",PythonAiExtensions.extract(raw,new AiOptions(false,null,1000L),n.path("blocks"),PLAN_REF));return n;}
 static List<String> questions(ObjectNode n){var out=new ArrayList<String>();n.at("/extensions/blocks/decision_card/rows").forEach(r->out.add(r.path("question").asString()));return out;}
 @Test void lowSampleWithholdsEveryTargetBlock(){
  var n=insight(planResult("LOW",true));String low=PythonAiExtensions.WITHHELD_LOW_SAMPLE;
  for(String k:List.of("best_windows","duration_options")){assertFalse(n.get("blocks").has(k),k);assertEquals(low,n.at("/availability/"+k).asString(),k);}
  for(String k:List.of("segments","simulation.target_audience","goal_probability","recommended_plan")){assertFalse(n.at("/extensions/blocks").has(k),k);assertEquals(low,n.at("/extensions/availability/"+k).asString(),k);}
  assertFalse(n.at("/extensions/blocks").has("decision_card")); // 기간·목표·기간 길이·누가 올까 rows are all LG_REFERENCE here
  assertFalse(n.toString().contains("목표층"));assertFalse(n.toString().contains("target_visitors"));assertFalse(n.toString().contains("goal_advice"));
  PythonAiInsights.validateStored(n);
 }
 @Test void lowSampleKeepsTotalVisitorBlocksAndStripsPlanTargetFields(){
  var n=insight(planResult("LOW",false));
  assertEquals("with_program",n.at("/blocks/best_windows/objective").asString());assertEquals("총 관람객",n.at("/blocks/duration_options/what").asString());assertTrue(n.at("/blocks/duration_options").has("goal_advice"));
  assertEquals("총 관람객",n.at("/extensions/blocks/goal_probability/what").asString());
  var plan=n.at("/extensions/blocks/recommended_plan/result");assertEquals("PROVIDED_ALLOWLISTED_FIELDS_ONLY",n.at("/extensions/availability/recommended_plan").asString());
  for(String side:List.of("current","recommended")){assertFalse(plan.path(side).has("target_visitors"));assertEquals(100,plan.path(side).path("visitors").asInt());assertEquals(50,plan.path(side).path("goal_probability_pct").asInt());}
  assertFalse(plan.has("target_change_pct"));assertTrue(plan.has("visitors_change_pct"));
  assertEquals(List.of("언제 여는 것이 좋은가(기간)","목표 인원을 달성할 수 있나","기간을 늘리거나 줄이면"),questions(n)); // SIMULATOR rows stay, 누가 올까 does not
  assertFalse(n.toString().contains("목표층"));
  PythonAiInsights.validateStored(n);
 }
 @Test void okSampleKeepsTargetBlocksUnchanged(){
  var n=insight(planResult("OK",true));
  assertEquals("target",n.at("/blocks/best_windows/objective").asString());assertEquals("목표층 인원",n.at("/blocks/duration_options/what").asString());
  assertEquals("목표층 인원",n.at("/extensions/blocks/goal_probability/what").asString());assertEquals(30,n.at("/extensions/blocks/recommended_plan/result/current/target_visitors").asInt());assertTrue(n.at("/extensions/blocks/recommended_plan/result").has("target_change_pct"));
  assertEquals(List.of("언제 여는 것이 좋은가(기간)","목표 인원을 달성할 수 있나","기간을 늘리거나 줄이면",WHO),questions(n));
  PythonAiInsights.validateStored(n);
 }
 /** #34 participant-objective plan with an LG target-share comparison (current vs alternative dates). */
 static ObjectNode participantsPlan(String quality){
  var r=planResult(quality,false);((ObjectNode)r.get("best_windows")).put("objective","program_participants");
  var row=(ObjectNode)r.at("/decision_card/rows/0");row.put("answer",row.path("answer").asString().replace("총 예상 관람객","예상 전시 참여자"));
  for(String side:List.of("current","recommended"))((ObjectNode)r.at("/recommended_plan/result/"+side)).put("participants",80);
  ((ObjectNode)r.get("recommended_plan")).putObject("lg_comparison").put("start_date","2027-03-06").put("end_date","2027-03-21").put("current_pct",31.5).put("alternative_pct",28.0);
  return r;}
 @Test void lowSampleStripsLgComparisonFromParticipantPlan(){
  var n=insight(participantsPlan("LOW"));var plan=n.at("/extensions/blocks/recommended_plan");
  assertEquals("PROVIDED_ALLOWLISTED_FIELDS_ONLY",n.at("/extensions/availability/recommended_plan").asString());
  assertFalse(plan.has("lg_comparison"));assertFalse(n.toString().contains("\"current_pct\""));assertFalse(n.toString().contains("\"alternative_pct\""));
  assertEquals("2027-01-02",plan.at("/recommended_plan/start_date").asString());
  for(String side:List.of("current","recommended")){assertEquals(80,plan.at("/result/"+side+"/participants").asInt());assertFalse(plan.at("/result/"+side).has("target_visitors"));}
  PythonAiInsights.validateStored(n);
 }
 @Test void okSampleKeepsLgComparison(){
  var n=insight(participantsPlan("OK"));var lg=n.at("/extensions/blocks/recommended_plan/lg_comparison");
  assertEquals(31.5,lg.path("current_pct").asDouble());assertEquals(28.0,lg.path("alternative_pct").asDouble());assertEquals("2027-03-06",lg.path("start_date").asString());
  PythonAiInsights.validateStored(n);
 }
 @Test void storedLgComparisonUnderLowSampleIsRejected(){
  var ok=insight(participantsPlan("OK"));var low=insight(participantsPlan("LOW"));
  var t=low.deepCopy();((ObjectNode)t.at("/extensions/blocks/recommended_plan")).set("lg_comparison",ok.at("/extensions/blocks/recommended_plan/lg_comparison"));
  assertThrows(RuntimeException.class,()->PythonAiInsights.validateStored(t));
 }
 @Test void storedLowSampleTamperingIsRejected(){
  var ok=insight(planResult("OK",true));var lowT=insight(planResult("LOW",true));var lowTotal=insight(planResult("LOW",false));
  // L1 target block back under LOW
  var a=lowT.deepCopy();((ObjectNode)a.get("blocks")).set("best_windows",ok.at("/blocks/best_windows"));((ObjectNode)a.get("availability")).put("best_windows","PROVIDED_ALLOWLISTED_FIELDS_ONLY");assertThrows(RuntimeException.class,()->PythonAiInsights.validateStored(a));
  var a2=lowT.deepCopy();((ObjectNode)a2.get("blocks")).set("duration_options",ok.at("/blocks/duration_options"));((ObjectNode)a2.get("availability")).put("duration_options","PROVIDED_ALLOWLISTED_FIELDS_ONLY");assertThrows(RuntimeException.class,()->PythonAiInsights.validateStored(a2));
  // LOW reason without segments LOW (L1 and L2)
  var b=ok.deepCopy();((ObjectNode)b.get("blocks")).remove("best_windows");((ObjectNode)b.get("availability")).put("best_windows",PythonAiExtensions.WITHHELD_LOW_SAMPLE);assertThrows(RuntimeException.class,()->PythonAiInsights.validateStored(b));
  var b2=ok.deepCopy();((ObjectNode)b2.at("/extensions/blocks")).remove("recommended_plan");((ObjectNode)b2.at("/extensions/availability")).put("recommended_plan",PythonAiExtensions.WITHHELD_LOW_SAMPLE);assertThrows(RuntimeException.class,()->PythonAiInsights.validateStored(b2));
  // target fields back into a total-visitor plan
  var c=lowTotal.deepCopy();((ObjectNode)c.at("/extensions/blocks/recommended_plan/result/current")).put("target_visitors",30);assertThrows(RuntimeException.class,()->PythonAiInsights.validateStored(c));
  var c2=lowTotal.deepCopy();((ObjectNode)c2.at("/extensions/blocks/recommended_plan/result")).put("target_change_pct",0.0);assertThrows(RuntimeException.class,()->PythonAiInsights.validateStored(c2));
  // a plan or a target goal back while the goal was "목표층"
  var d=lowT.deepCopy();((ObjectNode)d.at("/extensions/blocks")).set("recommended_plan",lowTotal.at("/extensions/blocks/recommended_plan"));((ObjectNode)d.at("/extensions/availability")).put("recommended_plan","PROVIDED_ALLOWLISTED_FIELDS_ONLY");assertThrows(RuntimeException.class,()->PythonAiInsights.validateStored(d));
  var e=lowT.deepCopy();((ObjectNode)e.at("/extensions/blocks")).set("goal_probability",ok.at("/extensions/blocks/goal_probability"));((ObjectNode)e.at("/extensions/availability")).put("goal_probability","PROVIDED_ALLOWLISTED_FIELDS_ONLY");assertThrows(RuntimeException.class,()->PythonAiInsights.validateStored(e));
  // LG_REFERENCE 기간 row back into a LOW card
  var f=lowTotal.deepCopy();var row=ok.at("/extensions/blocks/decision_card/rows/0");((tools.jackson.databind.node.ArrayNode)f.at("/extensions/blocks/decision_card/rows")).add(row);assertThrows(RuntimeException.class,()->PythonAiInsights.validateStored(f));
 }
}
