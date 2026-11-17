package com.whatif.simulation.worker;

import com.sun.net.httpserver.HttpServer;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.aiclient.http.AiClientSettings;
import com.whatif.aiclient.http.HttpInternalAiClient;
import com.whatif.aiclient.stub.EnvelopeAiResultValidator;
import com.whatif.common.error.ApiException;
import com.whatif.simulation.domain.simulation.*;
import com.whatif.simulation.persistence.*;
import com.whatif.simulation.result.SimulationResultQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;

import static com.whatif.simulation.worker.Public14TestData.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real loopback HTTP + recorded repositories/transaction journal, not a PostgreSQL integration test. */
class Public14WorkerFlowTest {
    @SuppressWarnings("unchecked") static <T>T proxy(Class<T> type,BiFunction<String,Object[],Object> function) {
        return (T)Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},(p,m,a)->function.apply(m.getName(),a));
    }
    static final class Harness implements AutoCloseable {
        SimulationRow row=Public14TestData.row();SimulationResultRow result;SimulationResultRow staged;
        String status="QUEUED";int creates,reads,commits,rollbacks;boolean txActive,rejectCompletion,failCompletion;
        final HttpServer server;final SimulationWorker worker;final SimulationRepository simulations;final SimulationResultRepository results;
        Harness(boolean enabled) throws Exception {
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/",exchange->{
                assertFalse(txActive,"AI calls must be outside the result transaction");
                String response;int code;
                if(exchange.getRequestMethod().equals("POST")) {
                    creates++;code=202;var request=Public14TestData.request();
                    response="{\"ai_job_id\":\"aij_test_official\",\"simulation_id\":\""+request.simulationId()+"\",\"status\":\"ACCEPTED\",\"data_snapshot_id\":\""+request.dataSnapshotId()+"\",\"model_version\":\""+request.modelVersion()+"\",\"data_mode\":\"REAL\"}";
                } else if(exchange.getRequestURI().getPath().endsWith("/result")) {reads++;code=200;response=new AiJson().writeJobResult(ai(sample()));}
                else {code=200;response="{\"ai_job_id\":\"aij_test_official\",\"simulation_id\":\"sim_test_official\",\"status\":\""+status+"\",\"progress\":50,\"steps\":[{\"code\":\"PREDICT\",\"status\":\""+(status.equals("COMPLETED")?"COMPLETED":"RUNNING")+"\"}],\"error\":null}";}
                exchange.getRequestBody().readAllBytes();byte[] bytes=response.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(code,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();
            });server.start();
            simulations=proxy(SimulationRepository.class,(method,args)->{
                switch(method) {
                    case "claim": return row.status().isTerminal()?List.of():List.of(row);
                    case "findById": return Optional.of(row);
                    case "renewLease": assertEquals(row.version(),args[1]);row=copy(state(),row.errorJson(),row.dispatchState(),row.aiJobId());return Optional.of(row);
                    case "updateOwnedState": {
                        assertEquals(row.version(),args[1]);var change=(SimulationStateChange)args[2];
                        row=copy(change.state(),change.errorJson(),change.dispatchState(),change.aiJobId()==null?row.aiJobId():change.aiJobId());return Optional.of(row);
                    }
                    case "scheduleRetry", "schedulePoll": return QueueUpdateResult.applied(row);
                    case "completeOwned": {
                        assertTrue(txActive);assertEquals(row.version(),args[1]);
                        if(failCompletion)throw new DataAccessResourceFailureException("synthetic database failure");
                        if(rejectCompletion)return QueueUpdateResult.of(QueueUpdateResult.Outcome.NOT_OWNED);
                        row=copy(state().toCompleted(),null,DispatchState.DONE,row.aiJobId());return QueueUpdateResult.applied(row);
                    }
                    default: throw new AssertionError("Unexpected repository call: "+method);
                }
            });
            results=proxy(SimulationResultRepository.class,(method,args)->{
                if(method.equals("insert")) {assertTrue(txActive);assertNull(result);staged=(SimulationResultRow)args[0];return null;}
                if(method.equals("findBySimulationId"))return Optional.ofNullable(result);
                throw new AssertionError("Unexpected result call");
            });
            PlanRepository plans=proxy(PlanRepository.class,(method,args)->{assertFalse(txActive);return Optional.of(plan());});
            var manager=new AbstractPlatformTransactionManager() {
                SimulationRow before;
                @Override protected Object doGetTransaction(){return new Object();}
                @Override protected void doBegin(Object t,org.springframework.transaction.TransactionDefinition d){assertFalse(txActive);txActive=true;before=row;staged=null;}
                @Override protected void doCommit(DefaultTransactionStatus s){assertTrue(txActive);result=staged;staged=null;txActive=false;commits++;}
                @Override protected void doRollback(DefaultTransactionStatus s){row=before;staged=null;txActive=false;rollbacks++;}
            };
            InternalAiClient ai=HttpInternalAiClient.bai11(AiClientSettings.of(java.net.URI.create("http://127.0.0.1:"+server.getAddress().getPort()),"contract-test-only"));
            worker=new SimulationWorker(new WorkerDependencies(simulations,plans,results,ai,new EnvelopeAiResultValidator(List.of(support(false))),new TransactionTemplate(manager)),
                    new WorkerSettings(1,Duration.ofSeconds(30),Duration.ofSeconds(2),RetryBackoff.contractDefault(),false),Clock.fixed(NOW,ZoneOffset.UTC),enabled);
        }
        SimulationState state(){return new SimulationState(row.status(),row.progress(),row.currentStep(),row.errorJson()==null?null:new AiJson().errorCode(row.errorJson()),row.failedStep());}
        SimulationRow copy(SimulationState state,String error,DispatchState dispatch,String job){return Public14TestData.update(row,state,error,dispatch,job,row.version()+1);}
        JobOutcome tick(){return worker.runOnce().outcomeOf(row.simulationId());}
        void completeAI(){assertEquals(JobOutcome.DISPATCHED,tick());status="COMPLETED";}
        @Override public void close(){worker.close();server.stop(0);}
    }
    @Test void httpJobsFlowPublishesStoresAndRestores14() throws Exception {
        try(var h=new Harness(true)) {
            assertEquals(JobOutcome.DISPATCHED,h.tick());assertEquals("aij_test_official",h.row.aiJobId());
            assertEquals(JobOutcome.POLLED,h.tick());assertEquals(SimulationStatus.QUEUED,h.row.status());
            h.status="RUNNING";assertEquals(JobOutcome.POLLED,h.tick());assertEquals(SimulationStatus.RUNNING,h.row.status());
            h.status="COMPLETED";assertEquals(JobOutcome.COMPLETED,h.tick());assertEquals(SimulationStatus.COMPLETED,h.row.status());
            assertEquals(1,h.creates);assertEquals(1,h.reads);assertEquals(1,h.commits);assertEquals(0,h.rollbacks);
            assertEquals(sample(),JSON.readTree(h.result.publicResultJson()));
            var query=new SimulationResultQueryService(h.simulations,h.results);
            assertEquals(sample(),query.find(h.row.simulationId()));assertEquals(sample(),new SimulationResultQueryService(h.simulations,h.results).find(h.row.simulationId()));
            assertEquals(1,h.creates,"Read/restore must never create a new AI job");
        }
    }
    @Test void defaultGateRefuses14BeforeResultInsert() throws Exception {
        try(var h=new Harness(false)){h.completeAI();assertEquals(JobOutcome.FAILED,h.tick());assertNull(h.result);assertEquals(0,h.commits);}
    }
    @Test void lostVersionRollsBackStagedResultAndDoesNotComplete() throws Exception {
        try(var h=new Harness(true)){h.completeAI();h.rejectCompletion=true;assertEquals(JobOutcome.OWNERSHIP_LOST,h.tick());assertNull(h.result);assertEquals(1,h.rollbacks);assertFalse(h.row.status().hasResult());}
    }
    @Test void databaseFailureRollsBackThenRefetchesSameJobWithoutDispatchingAgain() throws Exception {
        try(var h=new Harness(true)) {
            h.completeAI();h.failCompletion=true;assertEquals(JobOutcome.RESULT_SAVE_RETRY,h.tick());assertNull(h.result);assertEquals(1,h.rollbacks);
            h.failCompletion=false;assertEquals(JobOutcome.COMPLETED,h.tick());assertEquals(1,h.creates);assertEquals(2,h.reads);assertEquals(1,h.commits);
        }
    }
    @Test void unknownPersistedVersionIsBlockedWithoutChangingData() throws Exception {
        try(var h=new Harness(true)) {
            h.completeAI();assertEquals(JobOutcome.COMPLETED,h.tick());var corrupted=sample();corrupted.put("contract_version","2.0.0");
            h.result=new SimulationResultRow(h.row.simulationId(),JSON.writeValueAsString(corrupted),h.result.aiResultJson(),NOW);
            var before=h.result;assertThrows(ApiException.class,()->new SimulationResultQueryService(h.simulations,h.results).find(h.row.simulationId()));
            assertSame(before,h.result);assertEquals(1,h.creates);
        }
    }
}
