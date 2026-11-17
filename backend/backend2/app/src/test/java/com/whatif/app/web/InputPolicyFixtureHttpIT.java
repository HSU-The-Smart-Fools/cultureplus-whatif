package com.whatif.app.web;
import org.junit.jupiter.api.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.DynamicPropertyRegistry;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.*;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@Tag("app-it")
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
 properties={"whatif.data-mode=MOCK","whatif.ai.client=fixture","whatif.demo-forecast-origin=2026-10-14","whatif.worker.enabled=false"})
class InputPolicyFixtureHttpIT {
 @LocalServerPort int port;
 static final JsonMapper JSON=JsonMapper.builder().build();
 @DynamicPropertySource static void database(DynamicPropertyRegistry p){
  p.add("spring.datasource.url",()->System.getenv("WHATIF_IT_DB_URL"));
  p.add("spring.datasource.username",()->System.getenv("WHATIF_IT_DB_USER"));
  p.add("spring.datasource.password",()->System.getenv("WHATIF_IT_DB_PASSWORD"));
 }
 ObjectNode body(){return (ObjectNode)JSON.readTree("""
 {"program_name":"입력 계약 시험","event_type":"EXHIBITION","description":"설명",
 "facility_id":"FAC_DEMO_001","start_date":"2026-11-16","end_date":"2026-11-29",
 "operating_schedule":{"days_of_week":["SAT","SUN"],"start_time":"14:00","end_time":"20:00"},"confirmed_attributes":[]}
 """);}
 HttpResponse<String> call(String path,ObjectNode b)throws Exception{
  var req=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/"+path));
  if(b==null)req.GET();else req.header("Content-Type","application/json").header("Idempotency-Key","POLICY_"+UUID.randomUUID()).POST(HttpRequest.BodyPublishers.ofString(b.toString()));
  return HttpClient.newHttpClient().send(req.build(),HttpResponse.BodyHandlers.ofString());
 }
 @Test void standardPolicyAndValidFixtureFlow()throws Exception{
  var policy=call("planner/input-policy",null);assertEquals(200,policy.statusCode());assertEquals("STANDARD",JSON.readTree(policy.body()).get("mode").asString());
  var b=body();var structure=JSON.createObjectNode().put("program_name",b.get("program_name").asString()).put("event_type","EXHIBITION").put("description","설명");
  assertEquals(200,call("plans/structure",structure).statusCode());
  var valid=call("simulations/validate",b);assertEquals(200,valid.statusCode());assertTrue(JSON.readTree(valid.body()).get("valid").asBoolean());
  assertEquals(202,call("simulations",b).statusCode());
 }
 @Test void fixtureMissingTimesRejectedAtP05AndP06()throws Exception{
  var b=body();var s=(ObjectNode)b.get("operating_schedule");s.remove("start_time");s.remove("end_time");
  assertEquals(400,call("simulations/validate",b).statusCode());assertEquals(400,call("simulations",b).statusCode());
 }
 @Test void fixtureMissingDescriptionRejectedAtP04P05P06()throws Exception{
  var b=body();b.remove("description");
  var structure=JSON.createObjectNode().put("program_name","이름").put("event_type","EXHIBITION");
  assertEquals(400,call("plans/structure",structure).statusCode());
  assertEquals(400,call("simulations/validate",b).statusCode());assertEquals(400,call("simulations",b).statusCode());
 }
}
