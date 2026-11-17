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
}
