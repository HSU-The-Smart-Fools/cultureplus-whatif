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
 public DemoAiClient(DemoBundle bundle,Duration timeout){delegate=new PythonSimulateClient(new AiClientSettings(URI.create("http://127.0.0.1:8000"),"nonsecret-demo-config-marker",Duration.ofSeconds(2),timeout,Duration.ofSeconds(1)),bundle::validate,bundle::validatePrediction,true,true);}
 public AttributeCandidates structure(StructureRequest r,String id){return delegate.structure(r,id);} public ValidateResponse validate(ValidateRequest r,String id){return delegate.validate(r,id);}
 public JobAccepted createJob(JobRequest r,String id){return delegate.createJob(r,id);} public JobStatus getJobStatus(String job,String id){return delegate.getJobStatus(job,id);}
 public JobResult getJobResult(String job,String id){return delegate.getJobResult(job,id);} public Health health(){return delegate.health();}
 public Map<String,Object> simulate(ExpectedRun ex,String id,Duration budget){return delegate.simulate(ex,id,budget);} public void validatePrediction(ExpectedRun ex,Map<String,Object> p){delegate.validatePrediction(ex,p);}
 public boolean optionalDailyInput(){return true;}
 public String outputContract(){return LocalPythonTestResult.INSIGHTS_VERSION;}
}
