package localdemo;
import com.whatif.aiclient.api.*;
import com.whatif.aiclient.stub.EnvelopeAiResultValidator;
import com.whatif.app.WhatIfApplication;
import com.whatif.wiring.B1Beans;
import com.whatif.common.hash.*;
import com.whatif.facility.api.*;
import com.whatif.facility.catalog.*;
import com.whatif.facility.stub.InMemoryFacilityCatalogGateway;
import com.whatif.scenario.api.ScenarioValidator;
import com.whatif.scenario.stub.BasicScenarioValidator;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.*;
import org.springframework.core.env.*;
import org.springframework.web.bind.annotation.*;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;

@Configuration(proxyBeanMethods=false)
@EnableAutoConfiguration
@ComponentScan(basePackages="com.whatif",excludeFilters=@ComponentScan.Filter(type=FilterType.ASSIGNABLE_TYPE,classes={B1Beans.class,WhatIfApplication.class}))
public class LocalAiDemoApplication {
 private static DemoBundle bundle;
 @Bean FacilityCatalog demoFacilityCatalog(){return ()->bundle.supports.keySet().stream().sorted().map(id->new FacilityRecord(new FacilitySnapshot(id,com.whatif.aiclient.model.OfficialFacilityMapping.NAMES.get(id),FacilityType.OTHER,null,null,null,null,null,true),List.of(),new Coverage(null,null,null,"UNVERIFIED_DEMO_ONLY"))).toList();}
 @Bean FacilityCatalogGateway demoFacilityGateway(FacilityCatalog c){return new InMemoryFacilityCatalogGateway(c);}
 @Bean ScenarioValidator demoScenarioValidator(){return new BasicScenarioValidator(true);}
 @Bean CanonicalHasher demoHasher(){return new Sha256CanonicalHasher();}
 @Bean AiResultValidator demoResultValidator(){return new EnvelopeAiResultValidator();}
 @Bean InternalAiClient demoAiClient(com.whatif.aiclient.http.InterviewCallLedger ledger){return new DemoAiClient(bundle,Duration.ofMillis(Long.parseLong(System.getenv().getOrDefault("DEMO_AI_TIMEOUT_MS","75000"))),ledger);}

 @RestController public static final class DemoInfo {
  @GetMapping("/demo/metadata") public Map<String,Object> info(){return Map.of("scope","UNVERIFIED_DEMO_ONLY","manifest_approved",false,"model_accuracy_verified",false,"as_of_status","UNKNOWN","test_window_first",bundle.first.toString(),"test_window_last",bundle.last.toString(),"facilities",bundle.supports.keySet());}
 }
 public static void main(String[] args)throws Exception{
  DemoBundle.require(args.length==0,"Demo does not accept application overrides");var env=System.getenv();DemoGuard.settings(env,System.getProperty("whatif.local-ai-demo"));DemoGuard.isolation();
  if("true".equals(env.get("DEMO_ALLOW_PAST")))System.setProperty("whatif.demo.allow-past","true");   // 채택안 시연 전용: 실증용 과거 날짜 허용(채택 시설만). 일반 실행기에는 없음
  bundle=DemoBundle.load(Path.of("/ai"),Path.of("/run/private"));
  String db=env.get("DEMO_DB_NAME"),password=Files.readString(Path.of("/run/private/db_password")).trim(),url="jdbc:postgresql://127.0.0.1:5432/"+db,token=Files.readString(Path.of("/run/private/db_marker")).trim();
  try(var connection=DriverManager.getConnection(url,"cp_demo",password);var statement=connection.createStatement();var rows=statement.executeQuery("select token from demo_guard.instance")){DemoBundle.require(rows.next()&&token.equals(rows.getString(1))&&!rows.next(),"Wrong demo database");}
  var properties=new HashMap<String,Object>();properties.put("spring.datasource.url",url);properties.put("spring.datasource.username","cp_demo");properties.put("spring.datasource.password",password);
  properties.put("spring.profiles.active","unverified-docker-demo");properties.put("server.address","127.0.0.1");properties.put("server.port",8080);properties.put("management.server.port",8080);
  properties.put("whatif.data-mode","REAL");properties.put("whatif.ai.client","demo-entrypoint-only");properties.put("whatif.ai.manifest","");properties.put("whatif.demo-forecast-origin","");
  properties.put("whatif.planning.first-date",bundle.first.toString());properties.put("whatif.planning.last-date",bundle.last.toString());
  properties.put("whatif.worker.enabled",true);properties.put("whatif.worker.max-concurrent-jobs",1);properties.put("whatif.worker.tick","1s");properties.put("whatif.worker.lease","30s");properties.put("whatif.worker.i03-resend-allowed",false);properties.put("whatif.simulation.public-result-v14-enabled",true);
  var environment=new StandardEnvironment();environment.getPropertySources().addFirst(new MapPropertySource("isolated-unverified-demo",properties));
  System.err.println("UNVERIFIED DEMO: Manifest not approved; as-of and accuracy unknown; I03 resend disabled.");
  new SpringApplicationBuilder(LocalAiDemoApplication.class).environment(environment).run();
 }
}
