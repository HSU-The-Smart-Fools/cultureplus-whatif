package com.whatif.simulation.persistence.jdbc;

import com.whatif.aiclient.dto.AiDtos.JobStatus;
import com.whatif.aiclient.stub.EnvelopeAiResultValidator;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.error.ApiException;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.RetryBackoff;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.SimulationRow;
import com.whatif.simulation.result.SimulationResultQueryService;
import com.whatif.simulation.status.PollAfterPolicy;
import com.whatif.simulation.status.SimulationStatusQueryService;
import com.whatif.simulation.status.SimulationStatusView;
import com.whatif.simulation.worker.AiJson;
import com.whatif.simulation.worker.JobOutcome;
import com.whatif.simulation.worker.SimulationWorker;
import com.whatif.simulation.worker.TickResult;
import com.whatif.simulation.worker.WorkerDependencies;
import com.whatif.simulation.worker.WorkerSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.whatif.simulation.persistence.jdbc.ScriptedAiClient.step;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 5D: I04 UNSUPPORTED → Public UNSUPPORTED 종료. 실제 PostgreSQL + B2 테스트 전용 ScriptedAiClient(MOCK/Stub 검증, 실제 AI 아님).
 * 결과 행 없음·폴링 중단·원인 보존·P07/P08 표현·deadline·소유권 경쟁·늦은 응답을 본다.
 */
class SimulationWorkerUnsupportedIT extends JdbcQueueTestSupport {

    private static final String SNAPSHOT = "mock_20261014_v1";
    private static final String MODEL = "mock_fixture_1.3";

    private final ScriptedAiClient ai = new ScriptedAiClient();
    private final List<SimulationWorker> workers = new ArrayList<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(4);

    @AfterEach
    void closeWorkers() throws InterruptedException {
        pool.shutdownNow();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        workers.forEach(SimulationWorker::close);
    }

    private SimulationWorker worker() {
        SimulationWorker w = new SimulationWorker(
                new WorkerDependencies(new JdbcSimulationRepository(db.jdbc), new JdbcPlanRepository(db.jdbc),
                        new JdbcSimulationResultRepository(db.jdbc), ai, new EnvelopeAiResultValidator(), db.tx),
                new WorkerSettings(2, LEASE, Duration.ofSeconds(2), RetryBackoff.contractDefault(), false),
                Clock.systemUTC());
        workers.add(w);
        return w;
    }

    private void insertWithJob(String id, SimulationStatus status, int progress, SimulationStep step) {
        insertRunnable(id, status, progress, step, null, null, DispatchState.POLLING, "JOB_" + id);
        db.jdbc.getJdbcTemplate().update("UPDATE simulation SET data_snapshot_id = ?, model_version = ? WHERE simulation_id = ?",
                SNAPSHOT, MODEL, id);
    }

    private static JobStatus unsupported(String jobId, int progress, Map<String, Object> error,
                                         com.whatif.aiclient.dto.AiDtos.Step... steps) {
        return new JobStatus(jobId, jobId.substring(4), "UNSUPPORTED", progress, List.of(steps), error);
    }

    private static Map<String, Object> aiError(String code) {
        java.util.LinkedHashMap<String, Object> e = new java.util.LinkedHashMap<>();
        e.put("code", code);
        e.put("message", code);
        e.put("field", null);
        e.put("details", Map.of());
        e.put("request_id", "REQ_AI_SIDE");
        return e;
    }

    private SimulationRow row(String id) {
        return simulations.findById(id).orElseThrow();
    }

    private int resultRows(String id) {
        Integer n = db.jdbc.getJdbcTemplate().queryForObject(
                "SELECT count(*) FROM simulation_result WHERE simulation_id = ?", Integer.class, id);
        return n == null ? -1 : n;
    }

    @Test
    @DisplayName("RUNNING → UNSUPPORTED: 422 원인 코드·AI 실패 단계·progress 보존, DONE·lease 해제, 결과 행 없음, 이후 claim·I04 없음")
    void runningToUnsupported() {
        insertWithJob("U1", SimulationStatus.RUNNING, 40, SimulationStep.PREDICT);
        ai.onStatus = id -> unsupported(id, 40, aiError("UNSUPPORTED_MOCK_SCENARIO"),
                step("DISPATCH", "COMPLETED"), step("PREDICT", "FAILED"), step("SAVE_RESULT", "SKIPPED"));
        SimulationWorker w = worker();

        assertEquals(JobOutcome.UNSUPPORTED, w.runOnce().outcomeOf("U1"));
        SimulationRow after = row("U1");
        assertEquals(SimulationStatus.UNSUPPORTED, after.status());
        assertEquals(DispatchState.DONE, after.dispatchState());
        assertNull(after.currentStep());
        assertEquals(SimulationStep.PREDICT, after.failedStep());
        assertEquals(40, after.progress());
        assertNull(after.leaseUntil());
        assertEquals("JOB_U1", after.aiJobId(), "ai_job_id preserved");
        assertJsonEquals("{\"code\":\"UNSUPPORTED_MOCK_SCENARIO\",\"message\":\"UNSUPPORTED_MOCK_SCENARIO\",\"field\":null,"
                + "\"details\":{},\"request_id\":\"REQ_U1\"}", after.errorJson());
        assertEquals(0, resultRows("U1"));
        assertEquals(0, ai.results("JOB_U1"), "no I05 for UNSUPPORTED");

        // 폴링 중단: 다음 tick들은 claim하지 않고 AI를 부르지 않는다.
        int calls = ai.totalCalls();
        setNextAttemptAt("U1", "-1 second");
        SimulationRow due = row("U1");
        assertTrue(w.runOnce().jobs().isEmpty());
        assertTrue(worker().runOnce().jobs().isEmpty());
        assertEquals(calls, ai.totalCalls());
        assertEquals(due, row("U1"));
    }

    @Test
    @DisplayName("QUEUED → UNSUPPORTED: AI error 없음 → error null(만들어 내지 않음), 실패 단계 없음, progress 0 보존")
    void queuedToUnsupportedWithoutCause() {
        insertWithJob("U2", SimulationStatus.QUEUED, 0, null);
        ai.onStatus = id -> unsupported(id, 0, null);
        assertEquals(JobOutcome.UNSUPPORTED, worker().runOnce().outcomeOf("U2"));
        SimulationRow after = row("U2");
        assertEquals(SimulationStatus.UNSUPPORTED, after.status());
        assertNull(after.errorJson());
        assertNull(after.failedStep());
        assertEquals(0, after.progress());
        assertEquals(DispatchState.DONE, after.dispatchState());
    }

    @Test
    @DisplayName("계약 밖·422 아닌 AI 코드(UNSUPPORTED_TARGET_WEEK·AI_UNAVAILABLE)는 공개 코드로 만들지 않고 error null, 상태는 UNSUPPORTED")
    void nonPublicCauseIsNotFabricated() {
        insertWithJob("U3", SimulationStatus.RUNNING, 30, SimulationStep.PREDICT);
        insertWithJob("U4", SimulationStatus.RUNNING, 30, SimulationStep.PREDICT);
        ai.onStatus = id -> unsupported(id, 30, aiError(id.equals("JOB_U3") ? "UNSUPPORTED_TARGET_WEEK" : "AI_UNAVAILABLE"));
        TickResult r = worker().runOnce();
        for (String id : List.of("U3", "U4")) {
            assertEquals(JobOutcome.UNSUPPORTED, r.outcomeOf(id), id);
            assertEquals(SimulationStatus.UNSUPPORTED, row(id).status(), id);
            assertNull(row(id).errorJson(), id);
            assertEquals(30, row(id).progress(), id);
        }
    }

    @Test
    @DisplayName("P07: UNSUPPORTED 200 모양(current_step null, poll 0, 원인 error, 단계 COMPLETED·FAILED·SKIPPED) / P08: 422 + 저장 원인 코드")
    void statusAndResultQueries() {
        insertWithJob("U5", SimulationStatus.RUNNING, 40, SimulationStep.PREDICT);
        insertWithJob("U6", SimulationStatus.RUNNING, 10, SimulationStep.PREDICT);
        ai.onStatus = id -> id.equals("JOB_U5")
                ? unsupported(id, 40, aiError("OUT_OF_SUPPORTED_RANGE"),
                        step("DISPATCH", "COMPLETED"), step("PREDICT", "FAILED"), step("SAVE_RESULT", "SKIPPED"))
                : unsupported(id, 10, null);
        worker().runOnce();

        SimulationStatusQueryService p07 = new SimulationStatusQueryService(simulations, new PollAfterPolicy(2000));
        SimulationStatusView v = p07.find("U5");
        assertEquals("UNSUPPORTED", v.status());
        assertNull(v.currentStep());
        assertEquals(0, v.pollAfterMs());
        assertEquals(40, v.progress());
        assertEquals("OUT_OF_SUPPORTED_RANGE", v.error().get("code").asString());
        assertEquals("REQ_U5", v.error().get("request_id").asString());
        assertEquals(List.of("COMPLETED", "FAILED", "SKIPPED"), v.steps().stream().map(SimulationStatusView.StepView::status).toList());
        SimulationStatusView noCause = p07.find("U6");
        assertNull(noCause.error());
        assertEquals(0, noCause.pollAfterMs());

        SimulationResultQueryService p08 = new SimulationResultQueryService(simulations, results);
        ApiException e = assertThrows(ApiException.class, () -> p08.find("U5"));
        assertEquals(ApiErrorCode.OUT_OF_SUPPORTED_RANGE, e.code());
        assertEquals(422, e.code().httpStatus());
        ApiException noCauseResult = assertThrows(ApiException.class, () -> p08.find("U6"));
        assertEquals(422, noCauseResult.code().httpStatus());
    }

    @Test
    @DisplayName("I04 UNSUPPORTED 응답 중 DB 시계로 deadline이 지나면 UNSUPPORTED가 아니라 FAILED+AI_TIMEOUT")
    void unsupportedAfterDeadlineFailsWithTimeout() throws Exception {
        insertWithJob("U7", SimulationStatus.RUNNING, 50, SimulationStep.PREDICT);
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ai.onStatus = id -> unsupported(id, 50, aiError("UNSUPPORTED_FACILITY"));
        ai.duringCall = () -> {
            inCall.countDown();
            await(release);
        };
        Future<TickResult> a = pool.submit(worker()::runOnce);
        assertTrue(inCall.await(20, TimeUnit.SECONDS));
        setDeadline("U7", "-1 second");
        release.countDown();

        assertEquals(JobOutcome.DEADLINE_FAILED, a.get(30, TimeUnit.SECONDS).outcomeOf("U7"));
        assertEquals(SimulationStatus.FAILED, row("U7").status());
        assertEquals("AI_TIMEOUT", new AiJson().errorCode(row("U7").errorJson()));
        assertEquals(50, row("U7").progress());
    }

    @Test
    @DisplayName("I04 호출 중 lease를 잃으면(다른 worker 재선점) 늦은 UNSUPPORTED 응답으로 바꾸지 않는다")
    void lateUnsupportedAfterLeaseLoss() throws Exception {
        insertWithJob("U8", SimulationStatus.RUNNING, 20, SimulationStep.PREDICT);
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ai.onStatus = id -> unsupported(id, 20, aiError("UNSUPPORTED_FACILITY"));
        ai.duringCall = () -> {
            inCall.countDown();
            await(release);
        };
        Future<TickResult> a = pool.submit(worker()::runOnce);
        assertTrue(inCall.await(20, TimeUnit.SECONDS));
        expireLease("U8");
        SimulationRow byB = simulations.claim(1, LEASE).get(0);
        release.countDown();

        assertEquals(JobOutcome.OWNERSHIP_LOST, a.get(30, TimeUnit.SECONDS).outcomeOf("U8"));
        assertEquals(SimulationStatus.RUNNING, row("U8").status());
        assertEquals(byB.version(), row("U8").version());
        assertNull(row("U8").errorJson());
    }

    @Test
    @DisplayName("이미 종료(COMPLETED·FAILED)된 작업은 늦은 UNSUPPORTED가 바꾸지 못한다(저장소 조건: 비종료·version·lease)")
    void terminalNotOverwrittenByLateUnsupported() throws Exception {
        insertWithJob("U9", SimulationStatus.RUNNING, 10, SimulationStep.PREDICT);
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ai.onStatus = id -> unsupported(id, 10, aiError("UNSUPPORTED_FACILITY"));
        ai.duringCall = () -> {
            inCall.countDown();
            await(release);
        };
        Future<TickResult> a = pool.submit(worker()::runOnce);
        assertTrue(inCall.await(20, TimeUnit.SECONDS));
        expireLease("U9");
        SimulationRow byB = simulations.claim(1, LEASE).get(0);
        setDeadline("U9", "-1 minute");
        assertTrue(simulations.failOnDeadline("U9", byB.version(), SimulationStep.PREDICT, "AI_TIMEOUT", Instant.now()).applied());
        SimulationRow failed = row("U9");
        release.countDown();

        assertEquals(JobOutcome.OWNERSHIP_LOST, a.get(30, TimeUnit.SECONDS).outcomeOf("U9"));
        assertEquals(failed, row("U9"));

        insertRunnable("UC", SimulationStatus.COMPLETED, 100, null, null, null, DispatchState.DONE, "JOB_UC");
        SimulationRow completed = row("UC");
        assertEquals(com.whatif.simulation.persistence.QueueUpdateResult.Outcome.NOT_OWNED,
                simulations.finishUnsupported("UC", completed.version(), null, null, Instant.now()).outcome());
        assertEquals(completed, row("UC"));
    }

    @Test
    @DisplayName("worker 3개 동시 tick: UNSUPPORTED 작업 8건 모두 I04 정확히 한 번, 모두 UNSUPPORTED, 결과 행 없음")
    void competingWorkersFinishEachOnce() throws Exception {
        for (int i = 0; i < 8; i++) {
            insertWithJob(String.format("UM%02d", i), SimulationStatus.RUNNING, 20, SimulationStep.PREDICT);
        }
        ai.onStatus = id -> unsupported(id, 20, aiError("UNSUPPORTED_FACILITY"));
        List<SimulationWorker> three = List.of(worker(), worker(), worker());
        List<JobOutcome> outcomes = new java.util.concurrent.CopyOnWriteArrayList<>();
        for (int round = 0; round < 6; round++) {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<TickResult>> ticks = new ArrayList<>();
            for (SimulationWorker w : three) {
                ticks.add(pool.submit(() -> {
                    start.await();
                    return w.runOnce();
                }));
            }
            start.countDown();
            for (Future<TickResult> t : ticks) {
                t.get(60, TimeUnit.SECONDS).jobs().forEach(j -> outcomes.add(j.outcome()));
            }
        }
        assertEquals(8, outcomes.stream().filter(o -> o == JobOutcome.UNSUPPORTED).count(), outcomes.toString());
        for (int i = 0; i < 8; i++) {
            String id = String.format("UM%02d", i);
            assertEquals(1, ai.statuses("JOB_" + id), id);
            assertEquals(SimulationStatus.UNSUPPORTED, row(id).status(), id);
            assertEquals(0, resultRows(id), id);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("test latch timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
