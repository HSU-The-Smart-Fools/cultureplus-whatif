package com.whatif.aiclient.http;

import org.junit.jupiter.api.Test;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import static com.whatif.aiclient.http.OpenAiInterviewGatewayTest.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * NOT_SENT vs SENT. Only failures before the request body is handed to the HTTP client may release a reservation.
 * Every socket here is loopback; the official-endpoint cases only ever talk to a local fake proxy.
 */
class OpenAiInterviewDispatchTest {
    static final String KEY="synthetic-dispatch-secret";

    /** One-shot loopback TCP peer. The action sees the accepted socket; bytes it read are kept for assertions. */
    static final class RawPeer implements AutoCloseable {
        final ServerSocket socket;final StringBuffer seen=new StringBuffer();final ExecutorService pool=Executors.newCachedThreadPool();
        RawPeer(Consumer<RawPeer.Conn> action)throws IOException{socket=new ServerSocket(0,8,InetAddress.getLoopbackAddress());
            pool.submit(()->{while(!socket.isClosed()){try{var s=socket.accept();pool.submit(()->{try(s){action.accept(new Conn(s,seen));}catch(Exception ignored){}});}catch(IOException closed){return;}}});}
        int port(){return socket.getLocalPort();}
        public void close()throws IOException{socket.close();pool.shutdownNow();}
        record Conn(Socket s,StringBuffer seen){
            String readHead()throws IOException{var in=s.getInputStream();var b=new ByteArrayOutputStream();while(!b.toString(StandardCharsets.ISO_8859_1).contains("\r\n\r\n")){int c=in.read();if(c<0)break;b.write(c);}String head=b.toString(StandardCharsets.ISO_8859_1);seen.append(head);return head;}
            void write(String text)throws IOException{s.getOutputStream().write(text.getBytes(StandardCharsets.ISO_8859_1));s.getOutputStream().flush();}
        }
    }
    static int closedPort()throws IOException{try(var s=new ServerSocket(0,1,InetAddress.getLoopbackAddress())){return s.getLocalPort();}}
    static OpenAiInterviewGateway direct(URI endpoint,List<Map<String,Object>> audit,TestInterviewLedger ledger){return new OpenAiInterviewGateway(endpoint,KEY,"gpt-6-luna",Duration.ofSeconds(6),3,r->audit.add(new LinkedHashMap<>(r))).withLedger(ledger);}
    static OpenAiInterviewGateway viaProxy(int proxyPort,List<Map<String,Object>> audit,TestInterviewLedger ledger){return new OpenAiInterviewGateway(KEY,"gpt-6-luna",Duration.ofSeconds(6),3,r->audit.add(new LinkedHashMap<>(r))).withLedger(ledger).withLoopbackProxy(proxyPort);}

    @Test void refusedConnectionIsNotSentAndKeepsTheBudget()throws Exception{
        var ledger=new TestInterviewLedger();var audit=new ArrayList<Map<String,Object>>();var g=direct(URI.create("http://127.0.0.1:"+closedPort()+"/v1/chat/completions"),audit,ledger);
        // Five refused attempts on different jobs: none consumes one of the three calls.
        for(int i=0;i<5;i++){var r=g.obtain(withId(expected(true,4),"SIM_REFUSED_"+i),Duration.ofSeconds(10));assertEquals("PROVIDER_UNAVAILABLE",r.path("reason_code").asString());assertEquals("NOT_SENT",audit.getLast().get("dispatch"));}
        assertEquals(0,ledger.used());
        // The same job is answered from its ledger row and never dispatched again.
        int before=audit.size();var again=g.obtain(withId(expected(true,4),"SIM_REFUSED_0"),Duration.ofSeconds(10));
        assertEquals("PROVIDER_UNAVAILABLE",again.path("reason_code").asString());assertEquals(before,audit.size());
    }
    @Test void proxyThatRefusesTheTunnelIsNotSentAndNeverSeesTheKey()throws Exception{
        for(String reply:List.of("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n","")){
            try(var proxy=new RawPeer(c->{try{c.readHead();c.write(reply);}catch(IOException ignored){}})){
                var ledger=new TestInterviewLedger();var audit=new ArrayList<Map<String,Object>>();
                var r=viaProxy(proxy.port(),audit,ledger).obtain(expected(true,4),Duration.ofSeconds(10));
                assertEquals("PROVIDER_UNAVAILABLE",r.path("reason_code").asString());assertEquals("NOT_SENT",audit.getLast().get("dispatch"));assertEquals(0,ledger.used());
                assertTrue(proxy.seen.toString().startsWith("CONNECT api.openai.com:443 "),proxy.seen.toString());assertFalse(proxy.seen.toString().contains(KEY));
            }
        }
    }
    @Test void tlsFailureInsideTheTunnelIsRefundedOnlyIfTheBodyWasUntouched()throws Exception{
        // java.net.http may request the body while TLS is still negotiating (timing-dependent). Whichever way it goes,
        // the ledger must agree with the gate, and nothing readable (key/body) can leave before TLS exists.
        for(boolean waitForClientHello:new boolean[]{false,true}){
            try(var proxy=new RawPeer(c->{try{c.readHead();c.write("HTTP/1.1 200 Connection Established\r\n\r\n");if(waitForClientHello)c.s().getInputStream().read(new byte[512]);
                    c.write("this is not TLS\r\n\r\n");Thread.sleep(200);}catch(Exception ignored){}})){
                var ledger=new TestInterviewLedger();var audit=new ArrayList<Map<String,Object>>();
                var r=viaProxy(proxy.port(),audit,ledger).obtain(expected(true,4),Duration.ofSeconds(10));
                assertEquals("PROVIDER_UNAVAILABLE",r.path("reason_code").asString());
                var dispatch=audit.getLast().get("dispatch");assertTrue(Set.of("NOT_SENT","SENT").contains(dispatch));
                assertEquals("NOT_SENT".equals(dispatch)?0:1,ledger.used());assertFalse(proxy.seen.toString().contains(KEY));
            }
        }
    }
    @Test void deadlineBeforeConnectIsNotSent()throws Exception{
        // A peer that accepts TCP but never answers the CONNECT: the deadline fires before any body exists.
        try(var proxy=new RawPeer(c->{try{c.readHead();Thread.sleep(10_000);}catch(Exception ignored){}})){
            var ledger=new TestInterviewLedger();var audit=new ArrayList<Map<String,Object>>();
            var g=new OpenAiInterviewGateway(KEY,"gpt-6-luna",Duration.ofSeconds(1),3,r->audit.add(new LinkedHashMap<>(r))).withLedger(ledger).withLoopbackProxy(proxy.port());
            var r=g.obtain(expected(true,4),Duration.ofSeconds(10));
            assertEquals("INTERVIEW_TIMEOUT",r.path("reason_code").asString());assertEquals("NOT_SENT",audit.getLast().get("dispatch"));assertEquals(0,ledger.used());
        }
    }
    @Test void providerErrorAfterTheBodyStaysCharged()throws Exception{
        try(var server=new FakeAiServer()){server.handler=r->FakeAiServer.Reply.json(500,"{}");
            var ledger=new TestInterviewLedger();var audit=new ArrayList<Map<String,Object>>();
            var r=direct(server.baseUrl(),audit,ledger).obtain(expected(true,4),Duration.ofSeconds(10));
            assertEquals("PROVIDER_SERVER_ERROR",r.path("reason_code").asString());assertEquals("SENT",audit.getLast().get("dispatch"));assertEquals(1,ledger.used());assertEquals(1,server.calls());
        }
    }
    @Test void connectionLostAfterTheBodyIsUncertainAndStaysCharged()throws Exception{
        // The peer reads the whole request (headers + body) and hangs up without an answer: billing is unknown.
        try(var peer=new RawPeer(c->{try{var head=c.readHead();int n=Integer.parseInt(head.lines().filter(l->l.toLowerCase(Locale.ROOT).startsWith("content-length:")).findFirst().orElseThrow().substring(15).trim());c.s().getInputStream().readNBytes(n);}catch(Exception ignored){}})){
            var ledger=new TestInterviewLedger();var audit=new ArrayList<Map<String,Object>>();
            var r=direct(URI.create("http://127.0.0.1:"+peer.port()+"/v1/chat/completions"),audit,ledger).obtain(expected(true,4),Duration.ofSeconds(10));
            assertEquals("PROVIDER_UNAVAILABLE",r.path("reason_code").asString());assertEquals("SENT",audit.getLast().get("dispatch"));assertEquals(1,ledger.used());
            var again=direct(URI.create("http://127.0.0.1:"+closedPort()+"/v1/chat/completions"),new ArrayList<>(),ledger).obtain(expected(true,4),Duration.ofSeconds(10));
            assertEquals("PROVIDER_UNAVAILABLE",again.path("reason_code").asString());assertEquals(1,ledger.used());
        }
    }
    @Test void successIsSentAndCounted()throws Exception{
        try(var server=new FakeAiServer()){server.handler=r->FakeAiServer.Reply.json(200,response(4).toString());
            var ledger=new TestInterviewLedger();var audit=new ArrayList<Map<String,Object>>();
            assertEquals("COMPLETED",direct(server.baseUrl(),audit,ledger).obtain(expected(true,4),Duration.ofSeconds(10)).path("status").asString());
            assertEquals("SENT",audit.getLast().get("dispatch"));assertEquals(1,ledger.used());
        }
    }
    /** Collects what one subscription receives: body bytes, completion, or the refusal error. */
    static final class Probe implements Flow.Subscriber<java.nio.ByteBuffer>{
        final StringBuilder body=new StringBuilder();final CompletableFuture<Throwable> end=new CompletableFuture<>();
        public void onSubscribe(Flow.Subscription s){s.request(Long.MAX_VALUE);}
        public void onNext(java.nio.ByteBuffer b){body.append(StandardCharsets.UTF_8.decode(b));}
        public void onError(Throwable t){end.complete(t);}
        public void onComplete(){end.complete(null);}
    }
    @Test void bodyIsHandedOverAtMostOnce()throws Exception{
        // JDK 21.0.13+ re-sends a POST on its own when an HTTP/2 GOAWAY marks the stream unprocessed (and any JDK does
        // with jdk.httpclient.enableAllMethodRetry). Such a re-send is a second subscription: it must get no bytes.
        var gate=new OpenAiInterviewGateway.GatedBody("{\"once\":true}");
        var first=new Probe();gate.subscribe(first);assertNull(first.end.get(1,TimeUnit.SECONDS));assertEquals("{\"once\":true}",first.body.toString());
        var second=new Probe();gate.subscribe(second);
        assertInstanceOf(IOException.class,second.end.get(1,TimeUnit.SECONDS));assertEquals("",second.body.toString());
        assertFalse(gate.closeIfUnsent());// already sent once: stays SENT, never refunded
    }
    @Test void lostResponseIsTransmittedExactlyOnce()throws Exception{
        var bodies=new java.util.concurrent.atomic.AtomicInteger();
        try(var peer=new RawPeer(c->{try{var head=c.readHead();if(!head.startsWith("POST"))return;int n=Integer.parseInt(head.lines().filter(l->l.toLowerCase(Locale.ROOT).startsWith("content-length:")).findFirst().orElseThrow().substring(15).trim());
                if(c.s().getInputStream().readNBytes(n).length==n)bodies.incrementAndGet();}catch(Exception ignored){}})){
            var ledger=new TestInterviewLedger();var audit=new ArrayList<Map<String,Object>>();
            direct(URI.create("http://127.0.0.1:"+peer.port()+"/v1/chat/completions"),audit,ledger).obtain(expected(true,4),Duration.ofSeconds(10));
            Thread.sleep(300);
            assertEquals(1,bodies.get());assertEquals("SENT",audit.getLast().get("dispatch"));assertEquals(1,ledger.used());
        }
    }
    @Test void closedGateRefusesALateSubscription()throws Exception{
        var gate=new OpenAiInterviewGateway.GatedBody("{}");assertTrue(gate.closeIfUnsent());assertFalse(gate.closeIfUnsent());
        var error=new CompletableFuture<Throwable>();
        gate.subscribe(new Flow.Subscriber<>(){public void onSubscribe(Flow.Subscription s){s.request(1);}public void onNext(java.nio.ByteBuffer b){error.complete(new AssertionError("body leaked"));}public void onError(Throwable t){error.complete(t);}public void onComplete(){error.complete(new AssertionError("completed"));}});
        assertInstanceOf(IOException.class,error.get(1,TimeUnit.SECONDS));
        var opened=new OpenAiInterviewGateway.GatedBody("{}");
        opened.subscribe(new Flow.Subscriber<>(){public void onSubscribe(Flow.Subscription s){s.request(Long.MAX_VALUE);}public void onNext(java.nio.ByteBuffer b){}public void onError(Throwable t){}public void onComplete(){}});
        assertFalse(opened.closeIfUnsent());
    }
}
