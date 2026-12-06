package com.whatif.aiclient.http;

import com.whatif.aiclient.api.ExpectedRun;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/**
 * Optional separate Python process. Failure affects the interview block only, never the core predictor.
 * A timeout is reported as INTERVIEW_TIMEOUT for that request only: the local process has no paid call to fence,
 * so the next request is dispatched normally (no in-process fence that would last until restart).
 */
public final class PythonInterviewGateway implements InterviewGateway {
 private final URI base;private final Duration limit;
 public PythonInterviewGateway(){this.base=null;this.limit=Duration.ZERO;}
 public boolean configured(){return base!=null;}
 public PythonInterviewGateway(URI base,URI core,Duration limit){
  if(!"http".equals(base.getScheme())||!Set.of("127.0.0.1","localhost","[::1]").contains(base.getHost())||base.getUserInfo()!=null||base.getQuery()!=null||base.getFragment()!=null||base.getPort()==core.getPort()||limit.isZero()||limit.isNegative()||limit.compareTo(Duration.ofSeconds(120))>0)
   throw new IllegalArgumentException("Interview requires a separate loopback Python endpoint and <=120s budget");
  this.base=base;this.limit=limit;
 }
 public JsonNode obtain(ExpectedRun expected,Duration remaining){
  var scenario=expected.scenario();
  if(base==null)return unavailable("LLM_NOT_CONFIGURED");
  Duration budget=remaining.compareTo(limit)<0?remaining:limit;if(budget.toMillis()<100)return unavailable("INTERVIEW_TIMEOUT");
  var body=new LinkedHashMap<>(PythonSimulateMapper.request(scenario));body.put("interview",true);body.put("n_personas",scenario.aiOptions().nPersonas()==null?8:scenario.aiOptions().nPersonas());
  var active=new java.util.concurrent.atomic.AtomicReference<java.io.InputStream>();
  try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
   var task=pool.submit(()->{
    var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).followRedirects(HttpClient.Redirect.NEVER).build();
    String payload=PythonSimulateMapper.JSON.writeValueAsString(body);
    // 2026-11-29: interview-only endpoint first (no duplicate prediction work in the interview process); an older Python without it answers 404 -> legacy /simulate
    for(String path:List.of("/interview","/simulate")){
     var req=HttpRequest.newBuilder(base.resolve(path)).timeout(budget).header("Content-Type","application/json")
       .POST(HttpRequest.BodyPublishers.ofString(payload)).build();
     var response=client.send(req,HttpResponse.BodyHandlers.ofInputStream());
     try(var stream=response.body()){active.set(stream);
      if(path.equals("/interview")&&response.statusCode()==404){continue;}
      byte[] bytes=stream.readNBytes(2*1024*1024+1);if(response.statusCode()!=200||bytes.length>2*1024*1024)throw new IllegalArgumentException();
      var raw=PythonSimulateMapper.JSON.readTree(bytes);
      if(path.equals("/interview"))PythonSimulateMapper.interviewCompatibility(expected,raw);else PythonSimulateMapper.compatibility(expected,raw);
      return raw.path("result").path("interview");}
    }
    throw new IllegalArgumentException();
   });
   try{return task.get(budget.toMillis(),TimeUnit.MILLISECONDS);}
   catch(TimeoutException timeout){task.cancel(true);return unavailable("INTERVIEW_TIMEOUT");}
   // HttpRequest.timeout(budget) can fire before task.get(budget): same deadline, same code.
   catch(ExecutionException failed){task.cancel(true);return unavailable(failed.getCause() instanceof HttpTimeoutException?"INTERVIEW_TIMEOUT":"PROVIDER_UNAVAILABLE");}
   catch(InterruptedException interrupted){Thread.currentThread().interrupt();task.cancel(true);return unavailable("PROVIDER_UNAVAILABLE");}
   catch(Exception failed){task.cancel(true);return unavailable("PROVIDER_UNAVAILABLE");}
   finally{var stream=active.get();if(stream!=null)try{stream.close();}catch(Exception ignored){}pool.shutdownNow();}
  }catch(RuntimeException failure){return unavailable("PROVIDER_UNAVAILABLE");}
 }
 public static ObjectNode unavailable(String reason){return PythonSimulateMapper.JSON.createObjectNode().put("status","UNAVAILABLE").put("reason_code",reason);}
}
