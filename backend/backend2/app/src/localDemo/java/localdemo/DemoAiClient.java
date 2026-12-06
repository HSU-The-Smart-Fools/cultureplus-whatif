package localdemo;
import com.whatif.aiclient.api.*;
import com.whatif.aiclient.dto.AiDtos.*;
import com.whatif.aiclient.http.*;
import com.whatif.simulation.result.LocalPythonTestResult;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
/** Delegates all prediction logic to the existing B1 adapter. */
public final class DemoAiClient implements SynchronousAiClient {
 private final PythonSimulateClient delegate;
 public DemoAiClient(DemoBundle bundle,Duration timeout,InterviewCallLedger ledger){delegate=new PythonSimulateClient(new AiClientSettings(URI.create("http://127.0.0.1:8000"),"nonsecret-demo-config-marker",Duration.ofSeconds(2),timeout,Duration.ofSeconds(1)),bundle::validate,bundle::validatePrediction,true,true);
  boolean openai="true".equals(System.getenv("DEMO_OPENAI_INTERVIEW_ENABLED"));
  if(openai){
   if("true".equals(System.getenv("DEMO_INTERVIEW_ENABLED")))throw new IllegalArgumentException("Select one interview provider");
   delegate.withInterviews(com.whatif.aiclient.http.OpenAiInterviewSettings.create(name->System.getenv("DEMO_OPENAI_"+name.replace('-','_').toUpperCase(java.util.Locale.ROOT)),record->org.slf4j.LoggerFactory.getLogger("cultureplus.interview.usage").info("Interview usage {}",record)).withLedger(ledger));
  }
  if("true".equals(System.getenv("DEMO_INTERVIEW_ENABLED")))delegate.withInterviews(new PythonInterviewGateway(URI.create(System.getenv().getOrDefault("DEMO_INTERVIEW_BASE_URL","http://127.0.0.1:8001")),URI.create("http://127.0.0.1:8000"),Duration.ofSeconds(115)));   // 채택안: Gemini 무료 등급(호출 간격) 인터뷰가 75초를 넘음 → 시연 상한 115초(최대 120)
 }
 public AttributeCandidates structure(StructureRequest r,String id){return delegate.structure(r,id);} public ValidateResponse validate(ValidateRequest r,String id){return delegate.validate(r,id);}
 public JobAccepted createJob(JobRequest r,String id){return delegate.createJob(r,id);} public JobStatus getJobStatus(String job,String id){return delegate.getJobStatus(job,id);}
 public JobResult getJobResult(String job,String id){return delegate.getJobResult(job,id);} public Health health(){return delegate.health();}
 public Map<String,Object> simulate(ExpectedRun ex,String id,Duration budget){return delegate.simulate(ex,id,budget);} public void validatePrediction(ExpectedRun ex,Map<String,Object> p){delegate.validatePrediction(ex,p);}
 public boolean optionalDailyInput(){return true;}
 public boolean interviewConfigured(){return delegate.interviewConfigured();}
 public String outputContract(){return LocalPythonTestResult.INSIGHTS_VERSION;}
}
