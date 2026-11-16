package localdemo;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;
class DemoSafetyTest {
 static Map<String,String> valid(){return new HashMap<>(Map.of("DEMO_ACK","UNVERIFIED_DEMO_ONLY","DEMO_INSTANCE_ID","123456abcdef","DEMO_DB_NAME","cp_demo_123456abcdef"));}
 @Test void rejectsDefaultAndMismatchedDatabase(){assertThrows(IllegalStateException.class,()->DemoGuard.settings(valid(),null));var v=valid();v.put("DEMO_DB_NAME","whatif");assertThrows(IllegalStateException.class,()->DemoGuard.settings(v,"true"));}
 @TestFactory Stream<DynamicTest> rejectsDeploymentOverrides(){return Stream.of("SPRING_APPLICATION_JSON","SPRING_PROFILES_ACTIVE","JAVA_TOOL_OPTIONS","GEMINI_API_KEY","OPENAI_API_KEY","AI_BASE_URL","WHATIF_AI_MANIFEST").map(k->DynamicTest.dynamicTest(k,()->{var v=valid();v.put(k,"forbidden");assertThrows(IllegalStateException.class,()->DemoGuard.settings(v,"true"));}));}
 @Test void explicitDemoOnlySettings(){assertDoesNotThrow(()->DemoGuard.settings(valid(),"true"));}
 @Test void rejectsUnverifiedArtifactReplacement(@TempDir Path dir)throws Exception{
  var ai=dir.resolve("ai");var secret=dir.resolve("private");Files.createDirectories(ai);Files.createDirectories(secret);
  var files=DemoBundle.JSON.createArrayNode();var names=new ArrayList<>(List.of("assets/models/models.pkl","assets/data/facility_daily.parquet","assets/data/programs.parquet","assets/data/calendar.parquet","assets/data/lgu_fst_joint.parquet","assets/data/lgu_monthly.parquet","assets/data/lgu_catchment.parquet","assets/data/lgu_dow.parquet"));for(int i=0;i<12;i++)names.add("synthetic/test"+i);
  for(String name:names){var f=ai.resolve(name);Files.createDirectories(f.getParent());Files.writeString(f,"SYNTHETIC TEST ONLY");files.addObject().put("path",name).put("sha256",DemoBundle.sha(Files.readAllBytes(f)));}
  var inv=DemoBundle.JSON.createObjectNode();inv.set("files",files);byte[] bytes=inv.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);Files.write(secret.resolve("inventory.json"),bytes);
  var policy=DemoBundle.JSON.createObjectNode();policy.put("format","cultureplus-unverified-demo-1");policy.put("inventory_sha256",DemoBundle.sha(bytes));policy.put("model_sha256",DemoBundle.sha(Files.readAllBytes(ai.resolve("assets/models/models.pkl"))));policy.put("closure_method","PROTOTYPE_2025_ZERO_VISITOR_GE_80_PERCENT");policy.put("test_window_first","2026-11-17");policy.put("test_window_last","2026-12-31");var f=policy.putArray("facilities").addObject();f.put("facility_id","FAC_SEMA_BUKSEOUL");f.put("model_facility_key","SeMA_북서울미술관");f.putArray("closed_weekdays").add("MONDAY");Files.writeString(secret.resolve("policy.json"),policy.toString());
  var b=DemoBundle.load(ai,secret);assertEquals(Set.of(java.time.DayOfWeek.MONDAY),b.supports.get("FAC_SEMA_BUKSEOUL").closedWeekdays());
  Files.writeString(ai.resolve("assets/models/models.pkl"),"CHANGED");assertThrows(IllegalStateException.class,()->DemoBundle.load(ai,secret));
 }
}
