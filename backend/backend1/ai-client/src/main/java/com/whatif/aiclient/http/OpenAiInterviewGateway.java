package com.whatif.aiclient.http;

import com.whatif.aiclient.api.ExpectedRun;
import com.whatif.aiclient.model.PythonAiExtensions;
import com.whatif.scenario.model.AiOptions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import java.io.InputStream;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/** One bounded Chat Completions batch, synthetic people only. No Python/LG/survey prompt is forwarded. */
public final class OpenAiInterviewGateway implements InterviewGateway {
    public static final String BASIS="SYNTHETIC_PERSONAS_MINIMAL_PROGRAM";
    private static final URI ENDPOINT=URI.create("https://api.openai.com/v1/chat/completions");
    private final URI endpoint;
    private final String key,model;
    private final Duration limit;
    private final int maxCalls;
    private InterviewCallLedger ledger;
    private java.math.BigDecimal maxCostUsd=new java.math.BigDecimal("0.05");
    public OpenAiInterviewGateway withLedger(InterviewCallLedger ledger){this.ledger=Objects.requireNonNull(ledger);return this;}
    public OpenAiInterviewGateway withCostCeiling(java.math.BigDecimal ceiling){if(ceiling.signum()<=0||ceiling.compareTo(java.math.BigDecimal.ONE)>0)throw new IllegalArgumentException("Invalid interview cost ceiling");maxCostUsd=ceiling;return this;}
    private final AtomicBoolean fenced=new AtomicBoolean();
    private final Consumer<Map<String,Object>> audit;
    private java.net.ProxySelector proxy=new java.net.ProxySelector(){public java.util.List<java.net.Proxy> select(URI uri){return java.util.List.of(java.net.Proxy.NO_PROXY);}public void connectFailed(URI uri,java.net.SocketAddress address,java.io.IOException failure){}};
    public OpenAiInterviewGateway withLoopbackProxy(int port){if(port<1024||port>65535)throw new IllegalArgumentException("Invalid loopback proxy port");proxy=java.net.ProxySelector.of(new java.net.InetSocketAddress("127.0.0.1",port));return this;}

    public OpenAiInterviewGateway(String key,String model,Duration limit,int maxCalls,Consumer<Map<String,Object>> audit){
        this(ENDPOINT,key,model,limit,maxCalls,audit);
    }
    // Only package-local tests can replace the official endpoint. Never accept an arbitrary production key destination.
    OpenAiInterviewGateway(URI endpoint,String key,String model,Duration limit,int maxCalls,Consumer<Map<String,Object>> audit){
        if(!ENDPOINT.equals(endpoint)&&!("http".equals(endpoint.getScheme())&&"127.0.0.1".equals(endpoint.getHost())))throw new IllegalArgumentException("Unexpected OpenAI endpoint");
        if(!Set.of("gpt-6-luna","gpt-6.1-terra").contains(model)||limit.isNegative()||limit.isZero()||limit.compareTo(Duration.ofSeconds(120))>0||maxCalls<1||maxCalls>100)throw new IllegalArgumentException("Invalid interview settings");
        this.endpoint=endpoint;this.key=key==null?"":key.trim();this.model=model;this.limit=limit;this.maxCalls=maxCalls;this.audit=Objects.requireNonNull(audit);
    }
    public boolean configured(){return !key.isEmpty();}

    ObjectNode request(ExpectedRun expected){
        var s=expected.scenario();var options=s.aiOptions();int n=options.nPersonas()==null?8:options.nPersonas();
        if(n<4||n>24)throw new IllegalArgumentException("Invalid interview count");
        // Explicit field construction: NO name, free-text description, facility ID, prediction, LG aggregate or real-person grounding.
        var context=PythonSimulateMapper.JSON.createObjectNode();context.put("event_type",s.eventType().name());
        context.put("duration_days",ChronoUnit.DAYS.between(s.startDate(),s.endDate())+1);
        context.put("fee_type",s.fee()==null?"UNSPECIFIED":s.fee().feeType().name());
        var days=context.putArray("operating_days");s.operatingSchedule().daysOfWeek().forEach(d->days.add(d.name()));
        var body=PythonSimulateMapper.JSON.createObjectNode();body.put("model",model);body.put("store",false);body.put("reasoning_effort","none");
        body.put("max_completion_tokens",Math.min(16384,1024+n*512));body.putObject("response_format").put("type","json_object");
        var messages=body.putArray("messages");messages.addObject().put("role","system").put("content",
                "한국어 가상인터뷰를 JSON으로 생성한다. 모두 임의의 합성 인물이며 실제 설문이나 LG/실제 이용자 근거가 없다. 제공하지 않은 시설·개인 정보·방문량·검증 성능을 추정하거나 인용하지 않는다. 답변은 일반 문화 프로그램의 최소 조건에 대한 참고 의견이다. 개인정보·연락처·URL·코드·HTML을 출력하지 않는다.");
        messages.addObject().put("role","user").put("content","조건="+context+". 서로 다른 합성 관점으로 정확히 "+n+"개 답변. JSON 최상위는 answers 배열 하나만. 제공되지 않은 정보를 미공개 사실로 단정하지 말고 확인하고 싶다는 의견으로만 쓴다. 거의 같은 문장을 반복하지 않는다. 각 항목은 index(1부터 연속 정수), interest(1~5 정수), intent(가겠다/잘 모르겠다/안 가겠다), barrier, channel, comment, would_change_mind. 마지막 네 필드는 각각 한국어 80자 이하 문자열. 모든 필드를 포함한다. 숫자 확률이나 통계 요약은 생성하지 않는다.");
        return body;
    }

    public JsonNode obtain(ExpectedRun expected,Duration remaining){
        if(expected.scenario().aiOptions()==null||!Boolean.TRUE.equals(expected.scenario().aiOptions().interview()))return PythonInterviewGateway.unavailable("NOT_REQUESTED");
        if(key.isEmpty())return PythonInterviewGateway.unavailable("LLM_NOT_CONFIGURED");
        if(fenced.get())return PythonInterviewGateway.unavailable("PROVIDER_UNAVAILABLE");
        long optionalStarted=System.nanoTime();
        // Leave room for the short accounting transaction and the existing Worker checkpoint.
        Duration usable=remaining.minusSeconds(3);
        Duration budget=usable.compareTo(limit)<0?usable:limit;
        if(budget.toMillis()<100)return PythonInterviewGateway.unavailable("INTERVIEW_TIMEOUT");
        ObjectNode body;String fingerprint;InterviewCallLedger.Claim claim;
        int people=expected.scenario().aiOptions().nPersonas()==null?8:expected.scenario().aiOptions().nPersonas();
        try{
            body=request(expected);
            String content=InterviewOutputQuality.VERSION+"\n"+expected.forecastOrigin()+"\n"+expected.modelVersion()+"\n"+expected.dataSnapshotId()+"\n"+body+"\n"+PythonSimulateMapper.JSON.writeValueAsString(expected.scenario().toJsonTree());
            fingerprint=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            if(ledger==null)return PythonInterviewGateway.unavailable("BUDGET_UNAVAILABLE");
            java.math.BigDecimal inputPrice=new java.math.BigDecimal(model.equals("gpt-6-luna")?"0.10":"1.00");
            long inputBound=body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length+1024L;
            var reserve=inputPrice.multiply(java.math.BigDecimal.valueOf(inputBound+body.path("max_completion_tokens").asLong()*5)).movePointLeft(6).setScale(8,java.math.RoundingMode.CEILING);
            claim=ledger.reserve(expected.simulationId(),fingerprint,model,people,maxCalls,maxCostUsd,reserve);
            if(claim.decision()==InterviewCallLedger.Decision.CACHED){
                var raw=PythonSimulateMapper.JSON.createObjectNode();raw.set("interview",claim.result());
                var projected=PythonAiExtensions.extract(raw,new AiOptions(true,people,null)).path("blocks").path("interview");
                if(!PythonSimulateMapper.JSON.readTree(projected.toString()).equals(PythonSimulateMapper.JSON.readTree(claim.result().toString())))return PythonInterviewGateway.unavailable("INVALID_INTERVIEW_RESULT");
                return projected;
            }
            if(claim.decision()!=InterviewCallLedger.Decision.SEND)return PythonInterviewGateway.unavailable(switch(claim.decision()){
                case BUDGET_LIMIT->"BUDGET_LIMIT";case CONFLICT->"INTERVIEW_REQUEST_CONFLICT";case BUSY->"INTERVIEW_BUSY";default->"INTERVIEW_ALREADY_DISPATCHED";});
        }catch(Exception unavailable){return PythonInterviewGateway.unavailable("BUDGET_UNAVAILABLE");}
        long started=optionalStarted;var record=new LinkedHashMap<String,Object>();record.put("model",model);record.put("attempt",claim.ordinal());record.put("quality_policy",InterviewOutputQuality.VERSION);record.put("data_basis",BASIS);record.put("usage_known",false);record.put("estimated_cost_usd",null);
        var active=new AtomicReference<InputStream>();var pool=Executors.newVirtualThreadPerTaskExecutor();Future<JsonNode> task=null;
        // The request body is the only thing a provider can bill for. java.net.http asks for it only after the TCP
        // connection and the proxy tunnel succeeded (it may ask while TLS is still negotiating; that case stays SENT).
        // Closing this gate is atomic: once closed, it never opens.
        var gated=new GatedBody(body.toString());
        JsonNode answer=null;
        try{
            record.put("n_personas",expected.scenario().aiOptions().nPersonas()==null?8:expected.scenario().aiOptions().nPersonas());
            Duration dispatchBudget=budget.minusNanos(System.nanoTime()-optionalStarted);
            if(dispatchBudget.toMillis()<100)throw new TimeoutException();
            // No prompt, response text, API key or request identifier enters the audit.
            record.put("outcome","DISPATCHING");audit.accept(Collections.unmodifiableMap(record));
            var client=HttpClient.newBuilder().proxy(proxy).connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();
            var request=HttpRequest.newBuilder(endpoint).timeout(dispatchBudget).header("Content-Type","application/json").header("Authorization","Bearer "+key)
                    .POST(gated).build();
            task=pool.submit(()->{
                var response=client.send(request,HttpResponse.BodyHandlers.ofInputStream());
                try(var stream=response.body()){active.set(stream);byte[] bytes=stream.readNBytes(1024*1024+1);if(bytes.length>1024*1024)throw new Failure("INVALID_INTERVIEW_RESULT");
                    JsonNode root;try{root=PythonSimulateMapper.JSON.readTree(bytes);}catch(RuntimeException e){if(response.statusCode()==200)throw new Failure("INVALID_INTERVIEW_RESULT");root=PythonSimulateMapper.JSON.createObjectNode();}
                    if(response.statusCode()!=200)throw new Failure(error(response.statusCode(),root));return root;}
            });
            var root=task.get(dispatchBudget.toMillis(),TimeUnit.MILLISECONDS);usage(record,root.path("usage"));
            if(!root.path("model").isString()||!(root.path("model").asString().equals(model)||root.path("model").asString().startsWith(model+"-")))throw new Failure("INVALID_INTERVIEW_RESULT");
            var choice=root.path("choices").path(0);if(!"stop".equals(choice.path("finish_reason").asString()))throw new Failure("INVALID_INTERVIEW_RESULT");
            JsonNode content;try{content=PythonSimulateMapper.JSON.readTree(choice.path("message").path("content").asString());}catch(RuntimeException invalid){throw new Failure("INVALID_INTERVIEW_RESULT");}
            int n=(int)record.get("n_personas");var rows=content.path("answers");if(!rows.isArray()||rows.size()!=n)throw new Failure("INTERVIEW_COUNT_MISMATCH");
            if(!InterviewOutputQuality.acceptable(rows))throw new Failure("INTERVIEW_QUALITY_REJECTED");
            var interview=PythonSimulateMapper.JSON.createObjectNode().put("status","COMPLETED").put("meaningful",true).put("provider","openai:"+model).put("data_basis",BASIS).put("n_personas",n);
            var answers=interview.putArray("answers");int index=0;
            for(var a:rows){if(!a.path("index").isIntegralNumber()||a.path("index").asInt()!=++index)throw new Failure("INTERVIEW_COUNT_MISMATCH");
                var clean=answers.addObject();for(String k:List.of("interest","intent","barrier","channel","comment","would_change_mind")){if(!a.has(k))throw new Failure("INVALID_INTERVIEW_RESULT");clean.set(k,a.get(k));}}
            interview.putObject("summary");var raw=PythonSimulateMapper.JSON.createObjectNode();raw.set("interview",interview);
            var ext=PythonAiExtensions.extract(raw,new AiOptions(true,n,null));if(!ext.path("blocks").has("interview"))throw new Failure("INVALID_INTERVIEW_RESULT");
            record.put("outcome","COMPLETED");answer=ext.path("blocks").get("interview");
        // Timeout: this simulation keeps its INTERVIEW_TIMEOUT ledger row (never re-sent). No process-wide fence: the next
        // simulation goes through the DB ledger and its cost cap like any other request (OPENAI_INTERVIEW.md "타임아웃 뒤").
        }catch(TimeoutException timeout){record.put("outcome","INTERVIEW_TIMEOUT");answer=PythonInterviewGateway.unavailable("INTERVIEW_TIMEOUT");}
        catch(Exception failed){String code=failed instanceof Failure f?f.code:failed instanceof ExecutionException e&&e.getCause() instanceof Failure f?f.code:failed instanceof ExecutionException e&&e.getCause() instanceof java.net.http.HttpTimeoutException?"INTERVIEW_TIMEOUT":"PROVIDER_UNAVAILABLE";
            if(failed instanceof InterruptedException)Thread.currentThread().interrupt();if(Set.of("AUTH_FAILED","BILLING_LIMIT").contains(code))fenced.set(true);record.put("outcome",code);answer=PythonInterviewGateway.unavailable(code);}
        // NOT_SENT only when the body was provably never handed over (connect or proxy-tunnel failure, or a deadline
        // before that). A TLS failure is NOT_SENT only if it happened before the body was requested.
        // Everything else stays SENT: an uncertain call is never refunded or re-sent.
        finally{record.put("dispatch",gated.closeIfUnsent()?"NOT_SENT":"SENT");if(task!=null)task.cancel(true);var stream=active.get();if(stream!=null)try{stream.close();}catch(Exception ignored){}pool.shutdownNow();pool.close();record.put("elapsed_ms",TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started));try{var storedRaw=PythonSimulateMapper.JSON.createObjectNode();storedRaw.set("interview",answer);answer=PythonAiExtensions.extract(storedRaw,new AiOptions(true,people,null)).path("blocks").get("interview");ledger.finish(expected.simulationId(),fingerprint,Collections.unmodifiableMap(record),answer);record.put("ledger_recorded",true);}catch(RuntimeException unavailable){fenced.set(true);record.put("ledger_recorded",false);}try{audit.accept(Collections.unmodifiableMap(record));}catch(RuntimeException ignored){fenced.set(true);}}
        return answer;
    }
    private static String error(int status,JsonNode root){
        if(status==401||status==403)return "AUTH_FAILED";
        if(status==429)return Set.of("insufficient_quota","billing_hard_limit_reached").contains(root.path("error").path("code").asString())?"BILLING_LIMIT":"RATE_LIMIT";
        return status>=500?"PROVIDER_SERVER_ERROR":"PROVIDER_UNAVAILABLE";
    }
    private void usage(Map<String,Object> record,JsonNode usage){
        var input=usage.path("prompt_tokens");var output=usage.path("completion_tokens");
        if(!input.isIntegralNumber()||!output.isIntegralNumber()||!input.canConvertToLong()||!output.canConvertToLong()||input.asLong()<0||output.asLong()<0)return;
        if(input.asLong()>1_000_000||output.asLong()>16384){record.put("usage_anomaly",true);return;}
        record.put("usage_known",true);record.put("prompt_tokens",input.asLong());record.put("completion_tokens",output.asLong());
        var rate=new java.math.BigDecimal(model.equals("gpt-6-luna")?"0.10":"1.00");record.put("estimated_cost_usd",rate.multiply(java.math.BigDecimal.valueOf(input.asLong()).add(java.math.BigDecimal.valueOf(output.asLong()).multiply(java.math.BigDecimal.valueOf(5)))).movePointLeft(6));
    }
    private static final class Failure extends RuntimeException{final String code;Failure(String code){super(code);this.code=code;}}

    /**
     * Request body that records whether the HTTP client ever subscribed to it. java.net.http subscribes only after the
     * TCP connection and proxy tunnel are established, so an unsubscribed body proves the provider never received a
     * billable request. The converse is not claimed: the client may subscribe while TLS is still negotiating (JDK 21.0.2
     * and 21.0.13 both do), so such a TLS failure is conservatively treated as SENT.
     * {@link #closeIfUnsent()} atomically refuses any later subscription.
     * The body is handed over at most ONCE: one ledger reservation, one transmission. A second subscription means the
     * client is re-sending the POST on its own (e.g. JDK 21.0.13+ retries HTTP/2 streams a GOAWAY marks unprocessed,
     * or jdk.httpclient.enableAllMethodRetry); it is refused so the attempt fails as SENT/uncertain instead.
     */
    static final class GatedBody implements HttpRequest.BodyPublisher {
        private static final int IDLE=0,OPENED=1,CLOSED=2;
        private final HttpRequest.BodyPublisher delegate;
        private final AtomicInteger state=new AtomicInteger(IDLE);
        GatedBody(String body){delegate=HttpRequest.BodyPublishers.ofString(body);}
        @Override public long contentLength(){return delegate.contentLength();}
        @Override public void subscribe(Flow.Subscriber<? super java.nio.ByteBuffer> subscriber){
            if(state.compareAndSet(IDLE,OPENED)){delegate.subscribe(subscriber);return;}
            subscriber.onSubscribe(new Flow.Subscription(){public void request(long n){} public void cancel(){}});
            subscriber.onError(new java.io.IOException(state.get()==OPENED?"Interview request body already sent once; automatic re-send refused"
                    :"Interview dispatch closed before the request body was sent"));
        }
        /** True only when the body was never handed to the client; the body can then never be sent. */
        boolean closeIfUnsent(){return state.compareAndSet(IDLE,CLOSED);}
    }
}
