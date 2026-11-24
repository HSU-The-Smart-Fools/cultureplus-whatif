package com.whatif.simulation.worker;

import com.whatif.aiclient.api.*;
import com.whatif.aiclient.http.SyncFailure;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.simulation.persistence.*;
import com.whatif.simulation.domain.simulation.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.dao.DataAccessException;

/** Conservative one-POST execution. A durable SENT marker fences remote uncertainty across restarts. */
public final class SynchronousJobProcessor {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(SynchronousJobProcessor.class);
    private final WorkerDependencies deps;private final SyncExecutionStore store;private final WorkerSettings settings;
    private final SynchronousAiClient client;private final PublicResultComposer composer;
    public SynchronousJobProcessor(WorkerDependencies deps,SyncExecutionStore store,WorkerSettings settings,boolean v14){
        if(!v14)throw new IllegalArgumentException("Synchronous result creation requires explicit opt-in");
        if(!(deps.ai() instanceof SynchronousAiClient c))throw new IllegalArgumentException("Sync client required");
        this.deps=deps;this.store=store;this.settings=settings;this.client=c;this.composer=new PublicResultComposer(v14);
    }
    JobOutcome process(SimulationRow claimed){
        var owner=new AtomicReference<>(claimed);var snapshot=SyncExecutionSnapshot.read(claimed.aiRequestJson());
        try(var gate=store.tryGate()){
            if(gate==null)return JobOutcome.DISPATCH_DEFERRED;
            if(!client.outputContract().equals(snapshot.contract()))return fail(owner.get(),snapshot,ApiErrorCode.AI_RESPONSE_INVALID,List.of("SENT","UNCERTAIN").contains(snapshot.state()));
            if(store.remaining(claimed).isZero())return fail(owner.get(),snapshot,ApiErrorCode.AI_TIMEOUT,"SENT".equals(snapshot.state())||"UNCERTAIN".equals(snapshot.state()));
            if(gate.blocked(claimed.simulationId()))return fail(owner.get(),snapshot,ApiErrorCode.AI_UNAVAILABLE,false);
            if(List.of("SENT","UNCERTAIN").contains(snapshot.state()))return fail(owner.get(),snapshot,ApiErrorCode.AI_UNAVAILABLE,true);
            if(!List.of("NOT_SENT","RESULT_AVAILABLE").contains(snapshot.state()))return fail(owner.get(),snapshot,ApiErrorCode.INTERNAL_ERROR,false);
            Map<String,Object> prediction;
            if(snapshot.state().equals("RESULT_AVAILABLE"))prediction=snapshot.prediction();
            else {
                snapshot.state("SENT");var stamped=store.saveSnapshot(owner.get(),snapshot,false);
                if(stamped.isEmpty())return JobOutcome.OWNERSHIP_LOST;owner.set(stamped.get());
                Thread calling=Thread.currentThread();var heartbeat=Executors.newSingleThreadScheduledExecutor();
                long beat=Math.max(10,settings.lease().toMillis()/3);
                long[] lastRenew={System.nanoTime()};
                heartbeat.scheduleWithFixedDelay(()->{synchronized(owner){
                    if(heartbeat.isShutdown())return;
                    long sinceMs=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-lastRenew[0]);
                    try{var fresh=deps.simulations().renewLease(owner.get().simulationId(),owner.get().version(),settings.lease());
                        if(fresh.isPresent()){owner.set(fresh.get());lastRenew[0]=System.nanoTime();}
                        else{LOG.warn("Lease renewal lost for {} ({} ms since last renewal, lease {} ms); interrupting AI call",owner.get().simulationId(),sinceMs,settings.lease().toMillis());calling.interrupt();}
                    }catch(RuntimeException e){LOG.warn("Lease renewal failed for {} ({} ms since last renewal): {}; interrupting AI call",owner.get().simulationId(),sinceMs,e.getClass().getSimpleName());calling.interrupt();}
                }},beat,beat,TimeUnit.MILLISECONDS);
                try{
                    var r=snapshot.request();var ex=new ExpectedRun(r.simulationId(),null,r.forecastOrigin(),r.dataMode(),r.modelVersion(),r.dataSnapshotId(),List.of(),r.simulationRequest());
                    Duration budget=store.remaining(owner.get()).minusMillis(100);
                    if(budget.isNegative()||budget.isZero())throw new SyncFailure(ApiErrorCode.AI_TIMEOUT,false);
                    prediction=client.simulate(ex,owner.get().requestId(),budget);
                }catch(SyncFailure e){return failAfterHeartbeat(heartbeat,owner,snapshot,e.code(),e.uncertain());}
                catch(RuntimeException e){return failAfterHeartbeat(heartbeat,owner,snapshot,ApiErrorCode.AI_UNAVAILABLE,true);}
                finally{heartbeat.shutdownNow();synchronized(owner){/* joins an in-flight CAS before reading the version */}}
                if(Thread.currentThread().isInterrupted()){Thread.interrupted();return fail(owner.get(),snapshot,ApiErrorCode.AI_UNAVAILABLE,true);}
                snapshot.checkpoint(prediction);
                var checkpoint=store.saveSnapshot(owner.get(),snapshot,true);
                if(checkpoint.isEmpty())return JobOutcome.OWNERSHIP_LOST;owner.set(checkpoint.get());
            }
            // Never trust a recovered checkpoint without revalidating Public structure and identity at composition.
            var original=snapshot.request();
            client.validatePrediction(new ExpectedRun(original.simulationId(),null,original.forecastOrigin(),original.dataMode(),original.modelVersion(),original.dataSnapshotId(),List.of(),original.simulationRequest()),prediction);
            String publicJson=composer.composePrediction(owner.get(),deps.plans().findById(owner.get().planId()).orElseThrow(),prediction,"COMPLETED",owner.get().dataMode());
            if(com.whatif.simulation.result.LocalPythonTestResult.isLocal(snapshot.contract()))
                publicJson=com.whatif.simulation.result.LocalPythonTestResult.wrap(publicJson);
            var saved=new ResultSaver(deps.simulations(),deps.results(),deps.tx()).save(owner.get(),SimulationStatus.COMPLETED,publicJson,
                    "{\"transport\":\"PYTHON_SYNC_V1\",\"prediction\":"+tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(prediction)+"}",Instant.now());
            return saved.applied()?JobOutcome.COMPLETED:JobOutcome.OWNERSHIP_LOST;
        }catch(DataAccessException e){return JobOutcome.RESULT_SAVE_RETRY;}
        catch(RuntimeException e){try{return fail(owner.get(),snapshot,ApiErrorCode.AI_RESPONSE_INVALID,snapshot.state().equals("SENT"));}catch(RuntimeException ignored){return JobOutcome.ERROR;}}
    }
    private JobOutcome failAfterHeartbeat(ScheduledExecutorService heartbeat,AtomicReference<SimulationRow> owner,SyncExecutionSnapshot snapshot,ApiErrorCode code,boolean uncertain){
        heartbeat.shutdownNow();synchronized(owner){Thread.interrupted();return fail(owner.get(),snapshot,code,uncertain);}
    }
    private JobOutcome fail(SimulationRow row,SyncExecutionSnapshot snapshot,ApiErrorCode code,boolean uncertain){
        snapshot.state(uncertain?"UNCERTAIN":"RESOLVED_FAILURE");
        if(store.remaining(row).isZero())code=ApiErrorCode.AI_TIMEOUT;
        return store.fail(row,snapshot,code)?JobOutcome.FAILED:JobOutcome.OWNERSHIP_LOST;
    }
}
