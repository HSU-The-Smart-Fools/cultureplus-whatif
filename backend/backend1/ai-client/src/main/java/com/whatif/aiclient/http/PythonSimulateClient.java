package com.whatif.aiclient.http;

import com.whatif.aiclient.api.*;
import com.whatif.aiclient.dto.AiDtos.*;
import com.whatif.common.DataMode;
import com.whatif.common.error.ApiErrorCode;
import java.net.http.*;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.*;

/** One POST only; total deadline covers headers AND body, no redirect/retry/fallback. */
public final class PythonSimulateClient implements SynchronousAiClient {
    public static final int MAX_RESPONSE=2*1024*1024;
    private final HttpClient http;
    private final AiClientSettings settings;
    private final Function<ValidateRequest,ValidateResponse> admission;
    private final BiConsumer<ExpectedRun,Map<String,Object>> validator;
    private final boolean compatibility;
    private final boolean insights;
    private InterviewGateway interviews=new PythonInterviewGateway();
    public PythonSimulateClient withInterviews(InterviewGateway gateway){if(!insights)throw new IllegalArgumentException("Interview publication requires reviewed insights");this.interviews=Objects.requireNonNull(gateway);return this;}
    public boolean interviewConfigured(){return interviews.configured();}
    public PythonSimulateClient(AiClientSettings settings,Function<ValidateRequest,ValidateResponse> admission,
                                BiConsumer<ExpectedRun,Map<String,Object>> validator){
        this(settings,admission,validator,false);
    }
    public PythonSimulateClient(AiClientSettings settings,Function<ValidateRequest,ValidateResponse> admission,
                                BiConsumer<ExpectedRun,Map<String,Object>> validator,boolean compatibility){
        this(settings,admission,validator,compatibility,false);
    }
    public PythonSimulateClient(AiClientSettings settings,Function<ValidateRequest,ValidateResponse> admission,
                                BiConsumer<ExpectedRun,Map<String,Object>> validator,boolean compatibility,boolean insights){
        if(insights&&!compatibility)throw new IllegalArgumentException("AI insights require explicit Python compatibility");
        this.insights=insights;
        this.settings=settings;this.admission=admission;this.validator=validator;
        this.compatibility=compatibility;
        http=HttpClient.newBuilder().connectTimeout(settings.connectTimeout()).followRedirects(HttpClient.Redirect.NEVER).build();
    }
    public AttributeCandidates structure(StructureRequest r,String id){return new AttributeCandidates("sync-no-text-model-v1",List.of(),DataMode.REAL);}
    /**
     * P05/P06 precheck. An input the Python v3.2 grammar cannot carry is reported like any other business issue
     * (predictable=false + issues[code, Korean message, contract field]) so P05 answers 200 valid=false and P06 answers
     * 422 with details.issues, instead of a bare 422 without the cause. No HTTP call is made either way.
     */
    public ValidateResponse validate(ValidateRequest r,String id){
        if(r.simulationRequest().aiOptions()!=null&&!insights)return new ValidateResponse(true,false,null,null,List.of(),List.of(),List.of(),List.of(new com.whatif.common.Issue("OUT_OF_SUPPORTED_RANGE","확장 입력은 ai_insights 사용 경로에서만 지원합니다.","ai_options")),r.dataMode());
        var refusal=PythonSimulateMapper.refusal(r.simulationRequest());
        if(refusal.isPresent()){var x=refusal.get();
            return new ValidateResponse(x.code()!=ApiErrorCode.UNSUPPORTED_FACILITY,false,null,null,List.of(),List.of(),List.of(),
                    List.of(new com.whatif.common.Issue(x.code().name(),x.message(),x.field())),r.dataMode());
        }
        return admission.apply(r);
    }
    public JobAccepted createJob(JobRequest r,String id){throw new UnsupportedOperationException("Synchronous client has no AI Jobs");}
    public JobStatus getJobStatus(String job,String id){throw new UnsupportedOperationException("Synchronous client has no AI Jobs");}
    public JobResult getJobResult(String job,String id){throw new UnsupportedOperationException("Synchronous client has no AI Jobs");}
    public Health health(){throw new UnsupportedOperationException("Legacy health has model-loading side effects");}
    public String outputContract(){return insights?com.whatif.aiclient.model.PythonAiInsights.PUBLIC_VERSION:compatibility?com.whatif.aiclient.model.PythonSyncCompatibility.VERSION:"1.4.0";}
    public void validatePrediction(ExpectedRun ex,Map<String,Object> prediction){
        var pre=admission.apply(new ValidateRequest(ex.scenario(),List.of(),ex.forecastOrigin(),ex.dataMode()));
        if(!pre.predictable()||!Objects.equals(pre.modelVersion(),ex.modelVersion())||!Objects.equals(pre.dataSnapshotId(),ex.dataSnapshotId()))
            throw new SyncFailure(ApiErrorCode.AI_RESPONSE_INVALID,false);
        validator.accept(ex,prediction);
    }
    public Map<String,Object> simulate(ExpectedRun ex,String requestId,Duration budget){
        long started=System.nanoTime();
        PythonSimulateMapper.request(ex.scenario()); // same codes as before (e.g. UNSUPPORTED_FACILITY), thrown before any HTTP
        var pre=validate(new ValidateRequest(ex.scenario(),List.of(),ex.forecastOrigin(),ex.dataMode()),requestId);
        if(!pre.predictable()||!Objects.equals(pre.modelVersion(),ex.modelVersion())||!Objects.equals(pre.dataSnapshotId(),ex.dataSnapshotId()))
            throw new SyncFailure(ApiErrorCode.OUT_OF_SUPPORTED_RANGE,false);
        Duration timeout=budget.compareTo(settings.readTimeout())<0?budget:settings.readTimeout();
        if(timeout.isZero()||timeout.isNegative())throw new SyncFailure(ApiErrorCode.AI_TIMEOUT,false);
        byte[] body=PythonSimulateMapper.JSON.writeValueAsString(PythonSimulateMapper.request(ex.scenario())).getBytes(StandardCharsets.UTF_8);
        if(body.length>65536)throw new SyncFailure(ApiErrorCode.OUT_OF_SUPPORTED_RANGE,false);
        var request=HttpRequest.newBuilder(settings.baseUrl().resolve("/simulate")).timeout(timeout)
                .header("Content-Type","application/json; charset=utf-8").header("X-Request-Id",requestId)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        var stream=new AtomicReference<InputStream>();var pool=Executors.newVirtualThreadPerTaskExecutor();
        var future=pool.submit(()->{
            var response=http.send(request,HttpResponse.BodyHandlers.ofInputStream());
            try(var in=response.body()){
                stream.set(in);byte[] bytes=in.readNBytes(MAX_RESPONSE+1);
                if(bytes.length>MAX_RESPONSE)PythonSimulateMapper.invalid();
                if(response.statusCode()!=200)throw new SyncFailure(response.statusCode()==400?ApiErrorCode.INVALID_SCENARIO:ApiErrorCode.AI_UNAVAILABLE,false);
                String content=response.headers().firstValue("Content-Type").orElse("");
                if(!content.toLowerCase(Locale.ROOT).startsWith("application/json"))PythonSimulateMapper.invalid();
                try {return PythonSimulateMapper.JSON.readTree(bytes);}catch(RuntimeException e){PythonSimulateMapper.invalid();return null;}
            }
        });
        try{
            var root=future.get(Math.max(1,timeout.toMillis()),TimeUnit.MILLISECONDS);
            if(insights&&ex.scenario().aiOptions()!=null&&Boolean.TRUE.equals(ex.scenario().aiOptions().interview())){
                // Validate and retain core first. A separate process handles optional LLM work.
                PythonSimulateMapper.compatibility(ex,root);
                long left=budget.toMillis()-TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)-500;
                ((tools.jackson.databind.node.ObjectNode)root.path("result")).set("interview",interviews.obtain(ex,Duration.ofMillis(Math.max(0,left))));
            }
            try {var p=insights?PythonSimulateMapper.compatibilityWithInsights(ex,root):compatibility?PythonSimulateMapper.compatibility(ex,root):PythonSimulateMapper.prediction(ex,root);validatePrediction(ex,p);return p;}
            catch(SyncFailure e){throw e;}catch(RuntimeException e){throw new SyncFailure(ApiErrorCode.AI_RESPONSE_INVALID,false);}
        }catch(TimeoutException e){throw new SyncFailure(ApiErrorCode.AI_TIMEOUT,true);}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new SyncFailure(ApiErrorCode.AI_UNAVAILABLE,true);}
        catch(ExecutionException e){if(e.getCause() instanceof SyncFailure failure)throw failure;throw new SyncFailure(ApiErrorCode.AI_UNAVAILABLE,true);}
        finally{future.cancel(true);var in=stream.get();if(in!=null)try{in.close();}catch(Exception ignored){}pool.shutdownNow();}
    }
}
