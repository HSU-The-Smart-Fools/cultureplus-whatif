package localdemo;
import java.nio.file.*;
import java.util.*;
import static localdemo.DemoBundle.require;
/** Only a separate Docker demo entrypoint may run this; not a production profile switch. */
public final class DemoGuard {
 private DemoGuard(){}
 public static void settings(Map<String,String> env,String flag){
  require("true".equals(flag)&&"UNVERIFIED_DEMO_ONLY".equals(env.get("DEMO_ACK")),"Explicit demo acknowledgement required");
  require(env.getOrDefault("DEMO_DB_NAME","").matches("cp_demo_[a-f0-9]{12}"),"Dedicated demo DB required");
  require(env.getOrDefault("DEMO_INSTANCE_ID","").matches("[a-f0-9]{12}"),"Demo instance identity required");
  require(env.get("DEMO_DB_NAME").equals("cp_demo_"+env.get("DEMO_INSTANCE_ID")),"DB instance mismatch");
  for(String key:env.keySet())require(!key.startsWith("SPRING_")&&!List.of("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","GEMINI_API_KEY","OPENAI_API_KEY","AI_BASE_URL","WHATIF_AI_MANIFEST").contains(key),"Inherited deployment overrides or API keys forbidden");
 }
 public static void isolation()throws Exception{
  require(Files.isRegularFile(Path.of("/.dockerenv")),"Docker required");
  try(var interfaces=Files.list(Path.of("/sys/class/net"))){require(interfaces.allMatch(p->p.getFileName().toString().equals("lo")),"Loopback namespace only");}
  require(Files.readAllLines(Path.of("/proc/net/route")).size()==1,"Network egress forbidden");
 }
}
