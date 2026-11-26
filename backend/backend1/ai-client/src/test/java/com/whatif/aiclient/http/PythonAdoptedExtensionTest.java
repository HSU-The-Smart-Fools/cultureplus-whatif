package com.whatif.aiclient.http;
import com.whatif.aiclient.model.PythonAiExtensions;
import com.whatif.aiclient.OfficialContractSample;
import com.whatif.scenario.model.AiOptions;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** adopted(채택 기능) 블록: 값 검사 후 전달, 내부 errors 제외, 위험 문자열이면 블록 전체 보류, 이전 저장 결과(adopted 없음)도 검증 통과. */
class PythonAdoptedExtensionTest {
 static final tools.jackson.databind.json.JsonMapper JSON=OfficialContractSample.JSON;
 static tools.jackson.databind.node.ObjectNode raw(String quote){
  var r=JSON.createObjectNode();var a=r.putObject("adopted");a.put("version","adopted-2026-11-26");a.put("facility","국립중앙박물관");a.putArray("errors").addObject().put("feature","x").put("error","internal");
  var f=a.putObject("features");var ev=f.putObject("expected_visitors");ev.put("total",1619630);ev.put("per_day",14590);ev.putArray("weekly").addObject().put("week_start","2024-06-17").put("visitors",61770);
  var b=f.putObject("busy_days");b.put("status","OK");b.putArray("timeslot_by_weekday").addObject().put("weekday","토").putObject("shares_pct").put("오전(9~12시)",21).put("저녁(18~21시)",9);
  a.putObject("interview_v3").put("status","COMPLETED").putArray("quotes").addObject().put("thoughts",quote);
  return r;
 }
 @Test void passesCheckedValuesAndDropsErrors(){
  var ext=PythonAiExtensions.extract(raw("주말 오전에 가서 두 시간 정도 볼 것 같아요."),new AiOptions(false,null,null));
  assertEquals("PROVIDED_ALLOWLISTED_FIELDS_ONLY",ext.at("/availability/adopted").asString());
  assertEquals(1619630,ext.at("/blocks/adopted/features/expected_visitors/total").asLong());
  assertEquals(21,ext.at("/blocks/adopted/features/busy_days/timeslot_by_weekday/0/shares_pct").path("오전(9~12시)").asInt());
  assertTrue(ext.at("/blocks/adopted/errors").isMissingNode());
  PythonAiExtensions.validateStored(ext);
 }
 @Test void unsafeStringWithholdsWholeBlock(){
  var ext=PythonAiExtensions.extract(raw("자세한 건 https://example.com 참고"),new AiOptions(false,null,null));
  assertEquals("WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE",ext.at("/availability/adopted").asString());
  assertTrue(ext.at("/blocks/adopted").isMissingNode());
 }
 @Test void olderStoredResultWithoutAdoptedStillValid(){
  var ext=PythonAiExtensions.extract(JSON.createObjectNode(),new AiOptions(false,null,null));
  assertEquals("NOT_RETURNED_OR_NOT_CALCULABLE",ext.at("/availability/adopted").asString());
  ((tools.jackson.databind.node.ObjectNode)ext.get("availability")).remove("adopted");
  PythonAiExtensions.validateStored(ext);
 }
}
