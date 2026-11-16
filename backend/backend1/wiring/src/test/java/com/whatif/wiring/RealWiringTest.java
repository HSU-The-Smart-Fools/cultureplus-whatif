package com.whatif.wiring;

import com.sun.net.httpserver.HttpServer;
import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.api.AiResultValidator;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.common.DataMode;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.facility.catalog.FacilityCatalog;
import com.whatif.facility.catalog.RealFacilityCatalog;
import com.whatif.wiring.real.ManifestAiClient;
import com.whatif.wiring.real.ManifestSample;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class RealWiringTest {
    @TempDir Path temp;
    static final JsonMapper JSON=JsonMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
    static final LocalDate ORIGIN=LocalDate.parse("2026-11-15");
    Map<String,Object> properties(Path path) {
        var props=new HashMap<String,Object>();
        props.put("whatif.data-mode","REAL");props.put("whatif.ai.client","http");props.put("whatif.ai.contract","BAI-1.1.0");
        props.put("whatif.ai.manifest",path.toString()); props.put("whatif.ai.base-url","http://127.0.0.1:8000");
        props.put("whatif.ai.internal-api-key","test-only-key"); return props;
    }
    static AnnotationConfigApplicationContext context(Map<String,Object> props) {
        var ctx=new AnnotationConfigApplicationContext(); ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("real-test",props));
        ctx.register(B1Beans.class);
        try { ctx.refresh(); return ctx; } catch(RuntimeException e) { ctx.close(); throw e; }
    }
    static AiDtos.ValidateRequest request(String facility) {
        return new AiDtos.ValidateRequest(ManifestSample.facility(facility),List.of(),ORIGIN,DataMode.REAL);
    }
    @Test void realBeansUseSameManifestAndNoDemoCatalog() throws Exception {
        Path path=ManifestSample.create(temp);
        try(var ctx=context(properties(path))) {
            assertInstanceOf(ManifestAiClient.class,ctx.getBean(InternalAiClient.class));
            var catalog=ctx.getBean(FacilityCatalog.class); assertInstanceOf(RealFacilityCatalog.class,catalog);
            assertEquals(1,ctx.getBeansOfType(InternalAiClient.class).size()); assertEquals(1,ctx.getBeansOfType(AiResultValidator.class).size());
            assertTrue(catalog.find("FAC_SEMA_BUKSEOUL").orElseThrow().snapshot().supported());
            assertFalse(catalog.find("FAC_SEMA_PHOTO").orElseThrow().snapshot().supported()); assertTrue(catalog.find("FAC_DEMO_001").isEmpty());
            assertEquals(1,catalog.search(null,null,null,true).size());
        }
    }
    @Test void syncSelectsLocalPrecheckWithoutCallingAiOrWeakeningManifest() throws Exception{
        var p=properties(ManifestSample.create(temp));p.put("whatif.ai.client","python-sync");p.put("whatif.ai.contract","PYTHON-SIMULATE-1.0-COMPAT");p.put("whatif.ai.sync-compatibility-reviewed",true);p.put("whatif.ai.read-timeout","75s");
        try(var ctx=context(p)){
            var client=ctx.getBean(InternalAiClient.class);assertInstanceOf(com.whatif.aiclient.api.SynchronousAiClient.class,client);
            var response=client.validate(request("FAC_SEMA_BUKSEOUL"),"SYNC_TEST");assertTrue(response.predictable());
            assertTrue(response.inputs().stream().anyMatch(i->i.field().equals("operating_schedule")&&i.reasonCode().equals("DAILY_GRAIN_ONLY")));
            assertFalse(client.validate(request("FAC_SEMA_PHOTO"),"SYNC_TEST").predictable());
            assertThrows(UnsupportedOperationException.class,()->client.getJobStatus("NOT_A_JOB","SYNC_TEST"));
        }
        p.put("whatif.ai.manifest",temp.resolve("missing").toString());assertThrows(RuntimeException.class,()->context(p));
    }
    @TestFactory Stream<DynamicTest> syncMisconfigurationFailsClosed(){
        return Stream.of("MOCK","contract","remote","resend").map(name->DynamicTest.dynamicTest("sync "+name,()->{
            var dir=java.nio.file.Files.createTempDirectory(temp,"sync");var p=properties(ManifestSample.create(dir));
            p.put("whatif.ai.client","python-sync");p.put("whatif.ai.contract","PYTHON-SIMULATE-1.0-COMPAT");p.put("whatif.ai.sync-compatibility-reviewed",true);
            switch(name){case "MOCK"->p.put("whatif.data-mode","MOCK");case "contract"->p.put("whatif.ai.contract","BAI-1.1.0");case "remote"->p.put("whatif.ai.base-url","https://ai.example.invalid");case "resend"->p.put("whatif.worker.i03-resend-allowed",true);}
            assertThrows(RuntimeException.class,()->context(p));
        }));
    }
    @Test void finalPythonCompatibilityRequiresReviewAndPreservesManifestGuard()throws Exception{
        var p=properties(ManifestSample.create(temp));p.put("whatif.ai.client","python-sync");p.put("whatif.ai.contract","PYTHON-SIMULATE-1.0-COMPAT");
        assertThrows(RuntimeException.class,()->context(p));p.put("whatif.ai.sync-compatibility-reviewed",true);
        try(var ctx=context(p)){assertEquals(com.whatif.aiclient.model.PythonSyncCompatibility.VERSION,((com.whatif.aiclient.api.SynchronousAiClient)ctx.getBean(InternalAiClient.class)).outputContract());}
        p.put("whatif.ai.manifest",temp.resolve("missing").toString());assertThrows(RuntimeException.class,()->context(p));
    }
    @Test void reviewedInsightOptInSelectsV2WithoutBypassingManifest()throws Exception{
        var p=properties(ManifestSample.create(temp));p.put("whatif.ai.client","python-sync");p.put("whatif.ai.contract","PYTHON-SIMULATE-1.0-COMPAT");
        p.put("whatif.ai.sync-compatibility-reviewed",true);p.put("whatif.ai.python-insights-enabled",true);
        try(var ctx=context(p)){assertEquals(com.whatif.aiclient.model.PythonAiInsights.PUBLIC_VERSION,((com.whatif.aiclient.api.SynchronousAiClient)ctx.getBean(InternalAiClient.class)).outputContract());}
        p.put("whatif.ai.manifest",temp.resolve("absent").toString());assertThrows(RuntimeException.class,()->context(p));
    }
    @Test void resultValidatorReceivesApprovedSupportsFromSameManifest() throws Exception {
        Path path=ManifestSample.create(temp);var manifest=ManifestSample.JSON.readTree(java.nio.file.Files.readString(path));
        String model=manifest.get("model_version").asString(),snapshot=manifest.get("data_snapshot_id").asString();
        Path fixture=Path.of(System.getProperty("contract.examples")).resolve("../../../backend1/ai-client/src/test/resources/bai11/official-result.json").normalize();
        var original=JSON.readValue(java.nio.file.Files.readString(fixture),AiDtos.JobResult.class);
        var prediction=original.prediction();prediction.put("model_version",model);prediction.put("executed_model_version",model);prediction.put("data_snapshot_id",snapshot);
        @SuppressWarnings("unchecked") var runs=(List<Map<String,Object>>)prediction.get("scenario_runs");
        for(var run:runs){run.put("model_version",model);run.put("data_snapshot_id",snapshot);run.put("feature_set_version",manifest.get("feature_set_version").asString());}
        prediction.put("source_cutoffs",JSON.readValue(JSON.writeValueAsString(manifest.get("source_cutoffs")),List.class));
        @SuppressWarnings("unchecked") var cutoffs=(List<Map<String,Object>>)prediction.get("source_cutoffs");
        for(var cutoff:cutoffs)cutoff.put("reason_code",null);
        var result=new AiDtos.JobResult(original.aiJobId(),original.simulationId(),"COMPLETED",DataMode.REAL,ORIGIN,prediction);
        var expected=new com.whatif.aiclient.api.ExpectedRun(result.simulationId(),result.aiJobId(),ORIGIN,DataMode.REAL,model,snapshot,List.of(),ManifestSample.scenario());
        try(var ctx=context(properties(path))){
            var validator=ctx.getBean(AiResultValidator.class);var check=validator.check(expected,result);
            assertTrue(check.ok(),check.violations().toString());
            assertTrue(com.whatif.wiring.real.RealAiManifest.load(path).matchesSourceCutoffs(cutoffs));
            var deployed=com.whatif.wiring.real.RealAiManifest.load(path);
            var fake=(InternalAiClient)java.lang.reflect.Proxy.newProxyInstance(InternalAiClient.class.getClassLoader(),new Class<?>[]{InternalAiClient.class},
                    (proxy,method,args)->{if(method.getName().equals("getJobResult"))return result;throw new AssertionError("Unexpected AI call");});
            var guarded=new ManifestAiClient(fake,deployed);assertSame(result,guarded.getJobResult(result.aiJobId(),"request"));
            runs.getFirst().put("feature_set_version","wrong_features");
            assertThrows(AiClientException.class,()->guarded.getJobResult(result.aiJobId(),"request"));
            runs.getFirst().put("feature_set_version",manifest.get("feature_set_version").asString());
            cutoffs.getFirst().put("observed_through","2020-01-01");
            assertFalse(com.whatif.wiring.real.RealAiManifest.load(path).matchesSourceCutoffs(cutoffs));
            assertThrows(AiClientException.class,()->guarded.getJobResult(result.aiJobId(),"request"));
        }
    }
    @TestFactory Stream<DynamicTest> wrongRealConfigurationFailsAtStartup() {
        record Bad(String name,Consumer<Map<String,Object>> mutation) { }
        return Stream.of(
            new Bad("REAL with Fixture",p->p.put("whatif.ai.client","fixture")),
            new Bad("unknown mode",p->p.put("whatif.data-mode","MOK")),
            new Bad("MOCK with REAL contract",p->p.put("whatif.data-mode","MOCK")),
            new Bad("legacy REAL",p->p.put("whatif.ai.contract","legacy-1.3")),
            new Bad("missing manifest setting",p->p.remove("whatif.ai.manifest")),
            new Bad("missing manifest file",p->p.put("whatif.ai.manifest",temp.resolve("missing.json").toString())),
            new Bad("missing key",p->p.put("whatif.ai.internal-api-key","")),
            new Bad("unsafe resend",p->p.put("whatif.worker.i03-resend-allowed",true)),
            new Bad("lease shorter than HTTP budget",p->p.put("whatif.worker.lease","1s")),
            new Bad("invalid timeout",p->p.put("whatif.ai.read-timeout","0s")),
            new Bad("URL credentials",p->p.put("whatif.ai.base-url","http://user:do-not-log@localhost:8000")),
            new Bad("URL query",p->p.put("whatif.ai.base-url","http://localhost:8000?key=do-not-log")),
            new Bad("unsecured remote",p->p.put("whatif.ai.base-url","http://ai.example.invalid:8000"))
        ).map(b->DynamicTest.dynamicTest(b.name(),()->{
            Path dir=java.nio.file.Files.createTempDirectory(temp,"config"); var props=properties(ManifestSample.create(dir));
            b.mutation().accept(props); assertThrows(RuntimeException.class,()->context(props));
        }));
    }
    @Test void unsupportedInputsAreRejectedBeforeAnyNetworkCall() throws Exception {
        try(var ctx=context(properties(ManifestSample.create(temp)))) {
            var client=ctx.getBean(InternalAiClient.class);
            for(String id:List.of("UNKNOWN","FAC_SEMA_PHOTO")) {
                var result=client.validate(request(id),"req_local"); assertFalse(result.predictable());
                assertFalse(result.facilitySupported()); assertEquals("UNSUPPORTED_FACILITY",result.issues().getFirst().code());
            }
            var outside=new AiDtos.ValidateRequest(ManifestSample.scenario(),List.of(),LocalDate.parse("2026-11-13"),DataMode.REAL);
            var result=client.validate(outside,"req_local"); assertTrue(result.facilitySupported()); assertFalse(result.predictable());
            assertEquals("OUT_OF_SUPPORTED_RANGE",result.issues().getFirst().code());
        }
    }
    @Test void connectionRefusalIsAnErrorAndNeverFallsBackToFixture() throws Exception {
        int port; try(var socket=new ServerSocket(0)) { port=socket.getLocalPort(); }
        var props=properties(ManifestSample.create(temp)); props.put("whatif.ai.base-url","http://127.0.0.1:"+port);
        try(var ctx=context(props)) {
            var client=ctx.getBean(InternalAiClient.class);
            var failure=assertThrows(AiClientException.class,()->client.getJobStatus("job_test","req_test"));
            assertEquals(ApiErrorCode.AI_UNAVAILABLE,failure.code());
        }
    }
    @Test void wiredTransportTimesOutAndRejectsMalformedResponses() throws Exception {
        var count=new AtomicInteger(); var slow=new java.util.concurrent.atomic.AtomicBoolean(false);
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",ex->{
            count.incrementAndGet();
            try {
                if(slow.get())Thread.sleep(600);
                byte[] body="{\"unknown\":true}".getBytes(StandardCharsets.UTF_8);ex.sendResponseHeaders(200,body.length);ex.getResponseBody().write(body);
            } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
            catch(java.io.IOException ignored) { }
            finally { ex.close(); }
        }); server.start();
        try {
            var props=properties(ManifestSample.create(temp));props.put("whatif.ai.base-url","http://127.0.0.1:"+server.getAddress().getPort());
            props.put("whatif.ai.read-timeout","150ms");props.put("whatif.ai.connect-timeout","100ms");
            try(var ctx=context(props)) {
                assertEquals(0,count.get(),"Bean creation must not contact AI");var client=ctx.getBean(InternalAiClient.class);
                var invalid=assertThrows(AiClientException.class,()->client.getJobStatus("job","request"));assertEquals(ApiErrorCode.AI_RESPONSE_INVALID,invalid.code());
                slow.set(true);var timeout=assertThrows(AiClientException.class,()->client.getJobStatus("job","request"));assertEquals(ApiErrorCode.AI_TIMEOUT,timeout.code());
            }
        } finally { server.stop(0); }
    }
    @Test void wiredPrecheckPreservesDisclosuresAndRejectsChangedBundle() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);var calls=new AtomicInteger();
        Path path=ManifestSample.create(temp);var doc=ManifestSample.JSON.readTree(java.nio.file.Files.readString(path));
        String model=doc.get("model_version").asString(),snapshot=doc.get("data_snapshot_id").asString();
        var wrong=new java.util.concurrent.atomic.AtomicBoolean(false);
        var inputs=List.of(new AiDtos.InputApplication("operating_schedule","PARTIALLY_APPLIED","DAILY_GRAIN_ONLY"),
                new AiDtos.InputApplication("program_name","STORED","TEXT_NOT_USED_IN_MODEL"),new AiDtos.InputApplication("description","STORED","TEXT_NOT_USED_IN_MODEL"));
        server.createContext("/",ex->{
            calls.incrementAndGet();
            var response=new AiDtos.ValidateResponse(true,true,snapshot,wrong.get()?"other_model":model,List.of(),inputs,List.of(),List.of(),DataMode.REAL);
            byte[] body=JSON.writeValueAsBytes(response);ex.sendResponseHeaders(200,body.length);ex.getResponseBody().write(body);ex.close();
        });server.start();
        try {
            var props=properties(path);props.put("whatif.ai.base-url","http://127.0.0.1:"+server.getAddress().getPort());
            try(var ctx=context(props)) {
                var client=ctx.getBean(InternalAiClient.class);assertEquals(0,calls.get());
                var response=client.validate(request("FAC_SEMA_BUKSEOUL"),"request");assertTrue(response.predictable());assertEquals(model,response.modelVersion());
                wrong.set(true);var failure=assertThrows(AiClientException.class,()->client.validate(request("FAC_SEMA_BUKSEOUL"),"request"));
                assertEquals(ApiErrorCode.AI_RESPONSE_INVALID,failure.code());assertEquals(2,calls.get());
            }
        } finally {server.stop(0);}
    }
}
