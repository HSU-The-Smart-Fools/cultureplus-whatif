package com.whatif.aiclient.http;

import com.whatif.aiclient.api.ExpectedRun;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Optional separate Python process. Failure/uncertainty fences interviews only, never the core predictor. */
public final class PythonInterviewGateway implements InterviewGateway {
 private final URI base;private final Duration limit;private final AtomicBoolean fenced=new AtomicBoolean();
 public PythonInterviewGateway(){this.base=null;this.limit=Duration.ZERO;}
 public boolean configured(){return base!=null&&!fenced.get();}
 public PythonInterviewGateway(URI base,URI core,Duration limit){
  if(!"http".equals(base.getScheme())||!Set.of("127.0.0.1","localhost","[::1]").contains(base.getHost())||base.getUserInfo()!=null||base.getQuery()!=null||base.getFragment()!=null||base.getPort()==core.getPort()||limit.isZero()||limit.isNegative()||limit.compareTo(Duration.ofSeconds(30))>0)
   throw new IllegalArgumentException("Interview requires a separate loopback Python endpoint and <=30s budget");
  this.base=base;this.limit=limit;
 }
 public JsonNode obtain(ExpectedRun expected,Duration remaining){
  var scenario=expected.scenario();
  if(base==null)return unavailable("LLM_NOT_CONFIGURED");if(fenced.get())return unavailable("PROVIDER_UNAVAILABLE");
  Duration budget=remaining.compareTo(limit)<0?remaining:limit;if(budget.toMillis()<100)return unavailable("INTERVIEW_TIMEOUT");
  var body=new LinkedHashMap<>(PythonSimulateMapper.request(scenario));body.put("interview",true);body.put("n_personas",scenario.aiOptions().nPersonas()==null?8:scenario.aiOptions().nPersonas());
  var active=new java.util.concurrent.atomic.AtomicReference<java.io.InputStream>();
  try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
   var task=pool.submit(()->{
    var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).followRedirects(HttpClient.Redirect.NEVER).build();
    var req=HttpRequest.newBuilder(base.resolve("/simulate")).timeout(budget).header("Content-Type","application/json")
      .POST(HttpRequest.BodyPublishers.ofString(PythonSimulateMapper.JSON.writeValueAsString(body))).build();
    var response=client.send(req,HttpResponse.BodyHandlers.ofInputStream());
    try(var stream=response.body()){active.set(stream);byte[] bytes=stream.readNBytes(2*1024*1024+1);if(response.statusCode()!=200||bytes.length>2*1024*1024)throw new IllegalArgumentException();
     var raw=PythonSimulateMapper.JSON.readTree(bytes);PythonSimulateMapper.compatibility(expected,raw);return raw.path("result").path("interview");}
   });
   try{return task.get(budget.toMillis(),TimeUnit.MILLISECONDS);}
   catch(TimeoutException timeout){fenced.set(true);task.cancel(true);return unavailable("INTERVIEW_TIMEOUT");}
   catch(Exception failed){task.cancel(true);return unavailable("PROVIDER_UNAVAILABLE");}
   finally{var stream=active.get();if(stream!=null)try{stream.close();}catch(Exception ignored){}pool.shutdownNow();}
  }catch(RuntimeException failure){return unavailable("PROVIDER_UNAVAILABLE");}
 }
 public static ObjectNode unavailable(String reason){return PythonSimulateMapper.JSON.createObjectNode().put("status","UNAVAILABLE").put("reason_code",reason);}
}
