package com.whatif.simulation.worker;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.api.ResultCheck;
import com.whatif.common.DataMode;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.simulation.domain.simulation.*;
import com.whatif.simulation.persistence.*;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Proxy;
import java.time.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.*;

/** No database: exercise processor orchestration with recorded repository calls. JDBC guarantees are separate. */
class DispatchRecoveryPolicyTest {
    static final Instant NOW=Instant.parse("2026-11-15T00:00:00Z");
    final List<String> calls=new ArrayList<>();
    final List<SimulationStateChange> changes=new ArrayList<>();
    int creates;
    boolean lostOwnership;
    boolean malformedAcceptance;
    boolean rejectScheduling;
    AiClientException failure=new AiClientException(ApiErrorCode.AI_TIMEOUT,null,true,"test timeout",null);

    @SuppressWarnings("unchecked") static <T> T proxy(Class<T> type,BiFunction<String,Object[],Object> handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},(p,m,a)->handler.apply(m.getName(),a));
    }
    SimulationRow row(String job,long version,boolean expired) {
        return new SimulationRow("SIM_DEMO_001","PLN_DEMO_001","test_idempotency","hash","request_test","{}","{}","{}",
                requestJson(),"[]",job,DataMode.MOCK,LocalDate.parse("2026-10-14"),
                "mock_20261014_v1","mock_fixture_1.3",SimulationStatus.QUEUED,0,null,null,null,NOW,NOW,
                expired?NOW.minusSeconds(1):NOW.plusSeconds(180),job==null?DispatchState.PENDING:DispatchState.POLLING,
                0,NOW,NOW.plusSeconds(30),version);
    }
    private String requestJson() {
        try { return AiJsonTest.example("14_internal_job_request.json"); }
        catch (java.io.IOException e) { throw new IllegalStateException(e); }
    }
    SimulationJobProcessor processor(SimulationRow row,boolean allow) {
        SimulationRepository repo=proxy(SimulationRepository.class,(name,args)->{
            calls.add(name);
            return switch(name) {
                case "renewLease" -> { assertEquals(row.version(),args[1]); yield lostOwnership?Optional.empty():Optional.of(row); }
                case "updateOwnedState" -> { assertEquals(row.version(),args[1]); changes.add((SimulationStateChange)args[2]); yield Optional.of(row); }
                case "scheduleRetry", "schedulePoll" -> rejectScheduling?QueueUpdateResult.of(QueueUpdateResult.Outcome.NOT_OWNED):QueueUpdateResult.applied(row);
                case "failOnDeadline" -> lostOwnership?QueueUpdateResult.of(QueueUpdateResult.Outcome.NOT_OWNED):QueueUpdateResult.applied(row);
                default -> throw new AssertionError("Unexpected repository call "+name);
            };
        });
        InternalAiClient ai=proxy(InternalAiClient.class,(name,args)->{
            if(name.equals("createJob")) { creates++; if(malformedAcceptance)return null; throw failure; }
            if(name.equals("getJobStatus")) throw new AiClientException(ApiErrorCode.AI_UNAVAILABLE,"AI_JOB_NOT_FOUND",false,"missing job",null);
            throw new AssertionError("Unexpected AI call "+name);
        });
        PlanRepository plans=proxy(PlanRepository.class,(n,a)->{throw new AssertionError("No plan DB expected");});
        SimulationResultRepository results=proxy(SimulationResultRepository.class,(n,a)->{throw new AssertionError("No result DB expected");});
        return new SimulationJobProcessor(new WorkerDependencies(repo,plans,results,ai,(e,r)->new ResultCheck(List.of()),new TransactionTemplate()),
                new AiJson(),new WorkerSettings(1,Duration.ofSeconds(30),Duration.ofSeconds(2),RetryBackoff.contractDefault(),allow),Clock.fixed(NOW,ZoneOffset.UTC));
    }
    @Test void transientEligibilityDoesNotBypassDefaultResendGate() {
        var r=row(null,1,false);
        assertEquals(JobOutcome.FAILED,processor(r,false).process(r));
        assertEquals(1,creates); assertFalse(calls.contains("scheduleRetry"));
    }
    @Test void optInAndTransientAreBothRequired() {
        var r=row(null,1,false);
        assertEquals(JobOutcome.RETRY_SCHEDULED,processor(r,true).process(r));
        assertEquals(1,creates); assertTrue(changes.isEmpty());
    }
    @Test void permanentFailureIsNeverResentEvenWithOptIn() {
        failure=new AiClientException(ApiErrorCode.AI_RESPONSE_INVALID,"MODEL_OUTPUT_INVALID",false,"invalid result",null);
        var r=row(null,1,false);
        assertEquals(JobOutcome.FAILED,processor(r,true).process(r));
        assertFalse(calls.contains("scheduleRetry"));
    }
    @Test void conflictCannotBeOverriddenByRetryableFlag() {
        failure=new AiClientException(ApiErrorCode.IDEMPOTENCY_CONFLICT,null,true,"conflict",null);
        var r=row(null,1,false);
        assertEquals(JobOutcome.FAILED,processor(r,true).process(r));
        assertFalse(calls.contains("scheduleRetry"));
    }
    @Test void malformedAcceptanceIsPermanent() {
        malformedAcceptance=true; var r=row(null,1,false);
        assertEquals(JobOutcome.FAILED,processor(r,true).process(r));
        assertFalse(calls.contains("scheduleRetry"));
    }
    @Test void unknownPriorDispatchDoesNotSendBeforeIdempotencyApproval() {
        var r=row(null,2,false);
        assertEquals(JobOutcome.DISPATCH_DEFERRED,processor(r,false).process(r));
        assertEquals(0,creates); assertFalse(calls.contains("renewLease"));
    }
    @Test void missingStoredJobNeverCreatesReplacement() {
        var r=row("JOB_DEMO_001",2,false);
        assertEquals(JobOutcome.FAILED,processor(r,false).process(r));
        assertEquals(0,creates); assertFalse(calls.contains("scheduleRetry"));
    }
    @Test void deadlinePreventsAnyDispatch() {
        var r=row(null,1,true);
        assertEquals(JobOutcome.DEADLINE_FAILED,processor(r,true).process(r));
        assertEquals(0,creates); assertEquals(List.of("failOnDeadline"),calls);
    }
    @Test void lostLeasePreventsAnyDispatch() {
        lostOwnership=true; var r=row(null,1,false);
        assertEquals(JobOutcome.OWNERSHIP_LOST,processor(r,true).process(r));
        assertEquals(0,creates); assertTrue(changes.isEmpty());
    }
    @Test void lostOwnershipDuringRetryDoesNotOverwriteState() {
        rejectScheduling=true; var r=row(null,1,false);
        assertEquals(JobOutcome.OWNERSHIP_LOST,processor(r,true).process(r));
        assertTrue(changes.isEmpty());
    }
}
