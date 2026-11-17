package localintegration;

import com.whatif.aiclient.api.*;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.aiclient.http.*;
import com.whatif.aiclient.model.*;
import com.whatif.aiclient.stub.EnvelopeAiResultValidator;
import com.whatif.common.*;
import com.whatif.common.hash.*;
import com.whatif.facility.api.*;
import com.whatif.facility.catalog.*;
import com.whatif.facility.stub.InMemoryFacilityCatalogGateway;
import com.whatif.scenario.api.ScenarioValidator;
import com.whatif.scenario.stub.BasicScenarioValidator;
import com.whatif.simulation.persistence.*;
import com.whatif.simulation.worker.*;
import com.whatif.simulation.domain.simulation.RetryBackoff;
import com.whatif.simulation.result.*;
import com.whatif.wiring.B1Beans;
import com.whatif.app.WhatIfApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.core.env.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import java.nio.file.*;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.security.MessageDigest;
import java.sql.DriverManager;

/** Test sources ONLY. Not packaged in bootJar; no production setting can select this launcher. */
@Configuration(proxyBeanMethods=false)
@EnableAutoConfiguration
@ComponentScan(basePackages="com.whatif",excludeFilters={
 @ComponentScan.Filter(type=FilterType.ASSIGNABLE_TYPE,classes={B1Beans.class,WhatIfApplication.class}),
 @ComponentScan.Filter(type=FilterType.ANNOTATION,classes=TestConfiguration.class)})
public class LocalPythonIntegrationApplication {
 static final JsonMapper JSON=JsonMapper.builder().build();
 static final HttpClient HTTP=HttpClient.newHttpClient();
 static final String FAC="FAC_SEMA_BUKSEOUL";
 static String model,snapshot;
 static final LocalDate START=LocalDate.parse("2026-11-23"),END=LocalDate.parse("2026-12-06");
 static OfficialFacilityMapping.Support support(){return new OfficialFacilityMapping.Support(FAC,snapshot,model,START,END,Set.of(),Set.of(),false);}
 @Bean FacilityCatalog facilityCatalog(){return ()->List.of(new FacilityRecord(new FacilitySnapshot(FAC,OfficialFacilityMapping.NAMES.get(FAC),FacilityType.OTHER,null,null,null,null,null,true),List.of(),new Coverage(null,null,null,"UNVERIFIED_LOCAL_TEST_ONLY")));}
 @Bean FacilityCatalogGateway facilityCatalogGateway(FacilityCatalog c){return new InMemoryFacilityCatalogGateway(c);}
 @Bean ScenarioValidator scenarioValidator(){return new BasicScenarioValidator();}
 @Bean CanonicalHasher canonicalHasher(){return new Sha256CanonicalHasher();}
 @Bean AiResultValidator aiResultValidator(){return new EnvelopeAiResultValidator();}
 @Bean InternalAiClient internalAiClient(){
  var delegate=new PythonSimulateClient(new AiClientSettings(URI.create("http://127.0.0.1:8000"),"nonsecret-local-test-marker",Duration.ofSeconds(2),Duration.ofSeconds(60),Duration.ofSeconds(1)),r->{
   var s=r.simulationRequest();boolean ok=r.dataMode()==DataMode.REAL && FAC.equals(s.facilityId())&&START.equals(s.startDate())&&END.equals(s.endDate())&&s.confirmedAttributes().isEmpty();
   return new AiDtos.ValidateResponse(ok,ok,snapshot,model,List.of(),List.of(),List.of(),ok?List.of():List.of(new Issue("UNSUPPORTED_LOCAL_TEST_INPUT","Only the audited local test case is enabled","simulation_request")),DataMode.REAL);
  },(ex,p)->PythonSyncCompatibility.validate(ex,p,List.of(support())),true);
  return new SynchronousAiClient(){
   public AiDtos.AttributeCandidates structure(AiDtos.StructureRequest r,String id){return delegate.structure(r,id);}
   public AiDtos.ValidateResponse validate(AiDtos.ValidateRequest r,String id){return delegate.validate(r,id);}
   public AiDtos.JobAccepted createJob(AiDtos.JobRequest r,String id){return delegate.createJob(r,id);}
   public AiDtos.JobStatus getJobStatus(String job,String id){return delegate.getJobStatus(job,id);}
   public AiDtos.JobResult getJobResult(String job,String id){return delegate.getJobResult(job,id);}
   public AiDtos.Health health(){return delegate.health();}
   public Map<String,Object> simulate(ExpectedRun e,String id,Duration budget){return delegate.simulate(e,id,budget);}
   public void validatePrediction(ExpectedRun e,Map<String,Object> p){delegate.validatePrediction(e,p);}
   @Override public String outputContract(){return LocalPythonTestResult.VERSION;}
  };
 }
 static void require(boolean ok,String message){if(!ok)throw new IllegalStateException(message);}
 static void validateSettings(Map<String,String> env,String optIn){
  require("true".equals(optIn)&&"UNVERIFIED_LOCAL_ONLY".equals(env.get("LOCAL_AI_INTEGRATION_ACK")),"Explicit local test acknowledgement required");
  require(env.getOrDefault("LOCAL_AI_DB_NAME","").matches("cp_b_real_test_[a-f0-9]{12}"),"Dedicated test DB name required");
  require(env.getOrDefault("LOCAL_AI_DB_TOKEN","").matches("[a-f0-9]{64}"),"Dedicated test DB marker required");
  require(!env.containsKey("SPRING_PROFILES_ACTIVE")&&!env.containsKey("SPRING_APPLICATION_JSON")&&!env.containsKey("SPRING_CONFIG_LOCATION")&&!env.containsKey("SPRING_CONFIG_IMPORT")&&!env.containsKey("JAVA_TOOL_OPTIONS")&&!env.containsKey("JDK_JAVA_OPTIONS"),"No inherited deployment overrides allowed");
  require(env.getOrDefault("LOCAL_AI_MODEL_SHA","").matches("[a-f0-9]{64}")&&env.getOrDefault("LOCAL_AI_DATA_SHA","").matches("[a-f0-9]{64}"),"Artifact identities required");
 }
 static void verifyIsolation()throws Exception{
  require(Files.isRegularFile(Path.of("/.dockerenv")),"Docker isolation required");
  try(var interfaces=Files.list(Path.of("/sys/class/net"))){require(interfaces.allMatch(p->p.getFileName().toString().equals("lo")),"Loopback-only namespace required");}
  require(Files.readAllLines(Path.of("/proc/net/route")).size()==1,"External network routes forbidden");
  require(System.getenv("GEMINI_API_KEY")==null&&System.getenv("OPENAI_API_KEY")==null,"API keys forbidden");
  var inventoryBytes=Files.readAllBytes(Path.of("/evidence/inventory.json"));
  require(System.getenv("LOCAL_AI_DATA_SHA").equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(inventoryBytes))),"Inventory identity mismatch");
  require(System.getenv("LOCAL_AI_MODEL_SHA").equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(Path.of("/ai/assets/models/models.pkl"))))),"Model identity mismatch");
  var list=JSON.readTree(inventoryBytes).get("files");
  for(var f:list){String rel=f.get("path").asString().replaceFirst("^ai/prototype/","");var p=Path.of("/ai").resolve(rel).normalize();
   require(p.startsWith(Path.of("/ai")),"Invalid inventory path");var sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p)));
   require(sha.equals(f.get("sha256").asString()),"Artifact hash changed");
  }
 }
 static JsonNode http(int port,String path,JsonNode body,String key,int expected)throws Exception{
  var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(10));
  if(body==null)b.GET();else b.header("Content-Type","application/json").header("Idempotency-Key",key).POST(HttpRequest.BodyPublishers.ofString(body.toString()));
  var r=HTTP.send(b.build(),HttpResponse.BodyHandlers.ofString());require(r.statusCode()==expected,"Unexpected HTTP status: "+r.statusCode());return JSON.readTree(r.body());
 }
 public static void main(String[] args)throws Exception{
  var env=System.getenv();validateSettings(env,System.getProperty("whatif.local-ai-test"));verifyIsolation();
  String name=env.get("LOCAL_AI_DB_NAME"),url="jdbc:postgresql://127.0.0.1:5432/"+name,user="cp_local_test",password=env.get("LOCAL_AI_DB_PASSWORD");
  // Validate the unique DB marker BEFORE Boot creates the datasource or runs Flyway.
  try(var connection=DriverManager.getConnection(url,user,password);var statement=connection.createStatement();var rows=statement.executeQuery("select token from local_test_guard.local_integration_guard")){
   require(rows.next()&&env.get("LOCAL_AI_DB_TOKEN").equals(rows.getString(1))&&!rows.next(),"Isolated DB marker mismatch");
  }
  model="official_"+env.get("LOCAL_AI_MODEL_SHA");snapshot="snapshot_"+env.get("LOCAL_AI_DATA_SHA");
  Map<String,Object> p=new HashMap<>();p.put("server.address","127.0.0.1");p.put("server.port","8080");p.put("management.server.address","127.0.0.1");p.put("management.server.port","8081");
  p.put("spring.datasource.url",url);p.put("spring.datasource.username",user);p.put("spring.datasource.password",password);
  p.put("spring.profiles.active","local-ai-integration-test");p.put("whatif.data-mode","REAL");p.put("whatif.demo-forecast-origin","");
  p.put("whatif.ai.client","local-test-only-no-production-wiring");p.put("whatif.worker.enabled",false);p.put("whatif.worker.i03-resend-allowed",false);p.put("whatif.simulation.public-result-v14-enabled",true);
  var environment=new StandardEnvironment();environment.getPropertySources().addFirst(new MapPropertySource("test-only-enforced",p));
  var evidence=new LinkedHashMap<String,Object>();
  try(var app=new SpringApplicationBuilder(LocalPythonIntegrationApplication.class).environment(environment).run()){
   var db=app.getBean(JdbcTemplate.class);require(name.equals(db.queryForObject("select current_database()",String.class)),"Wrong DB");
   require(db.queryForObject("select count(*) from flyway_schema_history where success and version is not null",Integer.class)==5,"Expected five migrations");
   var input=JSON.readTree("""
    {"program_name":"Local unverified real-model test","event_type":"EXHIBITION","description":"Technical integration only",
    "facility_id":"FAC_SEMA_BUKSEOUL","start_date":"2026-11-23","end_date":"2026-12-06",
    "operating_schedule":{"days_of_week":["SAT","SUN"],"start_time":"14:00","end_time":"20:00","closed_dates":[]},"confirmed_attributes":[]}
    """);
   String key="LOCAL_TEST_"+UUID.randomUUID();var accepted=http(8080,"/api/v1/simulations",input,key,202);String id=accepted.get("simulation_id").asString();
   require("QUEUED".equals(db.queryForObject("select status from simulation where simulation_id=?",String.class,id)),"QUEUED not observed");
   require(accepted.equals(http(8080,"/api/v1/simulations",input,key,202)),"Idempotency mismatch");
   var changed=(ObjectNode)input.deepCopy();changed.put("program_name","Changed request");http(8080,"/api/v1/simulations",changed,key,409);
   var deps=new WorkerDependencies(app.getBean(SimulationRepository.class),app.getBean(PlanRepository.class),app.getBean(SimulationResultRepository.class),app.getBean(InternalAiClient.class),app.getBean(AiResultValidator.class),new TransactionTemplate(app.getBean(PlatformTransactionManager.class)));
   var settings=new WorkerSettings(1,Duration.ofMillis(900),Duration.ofMillis(50),new RetryBackoff(Duration.ofMillis(50),Duration.ofMillis(100)),false);
   var states=new LinkedHashSet<String>();states.add("QUEUED");boolean staleBlocked=false;long maxVersion=0,minRunningVersion=Long.MAX_VALUE;boolean runningHttp=false;
   try(var worker=new SimulationWorker(deps,settings,Clock.systemUTC(),true,app.getBean(SyncExecutionStore.class));var executor=Executors.newSingleThreadExecutor()){
    var future=executor.submit(worker::runOnce);long stop=System.nanoTime()+Duration.ofSeconds(75).toNanos();
    while(!future.isDone()&&System.nanoTime()<stop){
     var row=deps.simulations().findById(id).orElseThrow();states.add(row.status().name());maxVersion=Math.max(maxVersion,row.version());
     if(row.status().name().equals("RUNNING")){minRunningVersion=Math.min(minRunningVersion,row.version());
      staleBlocked|=deps.simulations().renewLease(id,row.version()-1,Duration.ofMillis(900)).isEmpty();
      var status=http(8080,"/api/v1/simulations/"+id+"/status",null,null,200);runningHttp|="RUNNING".equals(status.path("status").asString());
     }Thread.sleep(40);
    }future.get(10,TimeUnit.SECONDS);
   }
   var status=http(8080,"/api/v1/simulations/"+id+"/status",null,null,200);states.add(status.path("status").asString());require("COMPLETED".equals(status.path("status").asString()),"Worker did not complete");
   var result=http(8080,"/api/v1/simulations/"+id+"/result",null,null,200);PublicResultContract.requireValid(result);
   require(LocalPythonTestResult.VERSION.equals(result.path("contract_version").asString()),"Local envelope missing");
   var stored=JSON.readTree(db.queryForObject("select public_result_jsonb::text from simulation_result where simulation_id=?",String.class,id));require(stored.equals(result),"DB/P08 mismatch");
   require(result.equals(http(8080,"/api/v1/simulations/"+id+"/result",null,null,200)),"Saved result changed");
   require(db.queryForObject("select ai_job_id from simulation where simulation_id=?",String.class,id)==null,"Fake job ID");
   require(states.containsAll(List.of("QUEUED","RUNNING","COMPLETED"))&&runningHttp&&staleBlocked&&maxVersion>minRunningVersion,"Lease/heartbeat evidence missing");
   Files.writeString(Path.of("/out/p08-private.json"),result.toString());
   evidence.put("simulation_id",id);evidence.put("p06",202);evidence.put("p07",200);evidence.put("p08",200);evidence.put("states",states);evidence.put("db_matches_p08",true);evidence.put("duplicate_same_request",true);evidence.put("changed_request_http",409);evidence.put("stale_version_blocked",staleBlocked);evidence.put("heartbeat_version_advanced",maxVersion>minRunningVersion);evidence.put("contract_version",LocalPythonTestResult.VERSION);evidence.put("inner_version",result.at("/compatibility_result/contract_version").asString());evidence.put("verification",JSON.convertValue(result.get("verification"),Map.class));
   evidence.put("after_period_matches_weekly",result.at("/compatibility_result/prediction/consistency/after_period_matches_weekly_sum").asBoolean());evidence.put("delta_matches_period",result.at("/compatibility_result/prediction/consistency/delta_matches_reported_period").asBoolean());
   Files.writeString(Path.of("/out/integration-evidence.json"),JSON.writeValueAsString(evidence));System.out.println("LOCAL_UNVERIFIED_INTEGRATION_PASS");
  }
 }
}
