package com.whatif.simulation.persistence.jdbc;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.dto.AiDtos.JobAccepted;
import com.whatif.aiclient.dto.AiDtos.JobStatus;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.RetryBackoff;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.SimulationRow;
import com.whatif.simulation.worker.AiJson;
import com.whatif.simulation.worker.JobOutcome;
import com.whatif.simulation.worker.SimulationWorker;
import com.whatif.aiclient.stub.EnvelopeAiResultValidator;
import com.whatif.simulation.worker.TickResult;
import com.whatif.simulation.worker.WorkerDependencies;
import com.whatif.simulation.worker.WorkerSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.whatif.simulation.persistence.jdbc.ScriptedAiClient.status;
import static com.whatif.simulation.persistence.jdbc.ScriptedAiClient.step;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Worker(tick → claim → I03/I04 → 상태 반영·예약) 통합 테스트. 실제 PostgreSQL + B2 테스트 전용 ScriptedAiClient.
 * 스케줄러 대신 {@link SimulationWorker#runOnce()}로 tick을 하나씩 결정적으로 실행한다.
 */
class SimulationWorkerIT extends JdbcQueueTestSupport {

    private static final String SNAPSHOT = "mock_20261014_v1";   // examples/14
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

    private SimulationWorker worker(boolean i03ResendAllowed, int maxConcurrentJobs) {
        return worker(i03ResendAllowed, maxConcurrentJobs, Duration.ofSeconds(2));
    }

    private SimulationWorker worker(boolean i03ResendAllowed, int maxConcurrentJobs, Duration pollInterval) {
        SimulationWorker w = new SimulationWorker(
                new WorkerDependencies(new JdbcSimulationRepository(db.jdbc), new JdbcPlanRepository(db.jdbc),
                        new JdbcSimulationResultRepository(db.jdbc), ai, new EnvelopeAiResultValidator(), db.tx),
                new WorkerSettings(maxConcurrentJobs, LEASE, pollInterval, RetryBackoff.contractDefault(),
                        i03ResendAllowed), Clock.systemUTC());
        workers.add(w);
        return w;
    }

    private SimulationWorker worker() {
        return worker(false, 4);
    }

    /** P06이 접수한 직후 행: QUEUED·PENDING, ai_request_jsonb = examples/14(simulation_id만 교체). */
    private SimulationRow insertDispatchable(String id) {
        insertQueued(id);
        db.jdbc.getJdbcTemplate().update("""
                UPDATE simulation SET ai_request_jsonb = CAST(? AS jsonb), data_snapshot_id = ?, model_version = ?
                 WHERE simulation_id = ?""", aiRequestJson(id), SNAPSHOT, MODEL, id);
        return simulations.findById(id).orElseThrow();
    }

    /** I03가 이미 끝난 행(재기동 후 상태): status·progress·단계는 지정, POLLING + ai_job_id. */
    private void insertWithJob(String id, SimulationStatus status, int progress, SimulationStep step) {
        insertRunnable(id, status, progress, step, null, null, DispatchState.POLLING, "JOB_" + id);
        db.jdbc.getJdbcTemplate().update("UPDATE simulation SET data_snapshot_id = ?, model_version = ? WHERE simulation_id = ?",
                SNAPSHOT, MODEL, id);
    }

    private static String aiRequestJson(String id) {
        try {
            String example = Files.readString(Path.of(System.getProperty("contract.examples"), "14_internal_job_request.json"),
                    StandardCharsets.UTF_8);
            return example.replace("\"SIM_DEMO_001\"", "\"" + id + "\"");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private SimulationRow row(String id) {
        return simulations.findById(id).orElseThrow();
    }

    private void makeDue(String id) {
        setNextAttemptAt(id, "-1 second");
    }

    private String errorCode(String id) {
        return new AiJson().errorCode(row(id).errorJson());
    }

    // ---------------- tick·claim·I03 ----------------

    @Test
    @DisplayName("대상이 없으면 tick은 빈 결과로 끝나고 AI를 부르지 않는다")
    void emptyTick() {
        TickResult r = worker().runOnce();
        assertFalse(r.skipped());
        assertFalse(r.claimFailed());
        assertTrue(r.jobs().isEmpty());
        assertEquals(0, ai.totalCalls());
    }

    @Test
    @DisplayName("I03 접수: 저장된 요청 그대로·최초 request_id로 호출, ai_job_id 저장, POLLING, Public QUEUED 유지, 다음 폴링 예약")
    void dispatchStoresJobAndStartsPolling() {
        SimulationRow before = insertDispatchable("W1");

        TickResult r = worker().runOnce();
        assertEquals(JobOutcome.DISPATCHED, r.outcomeOf("W1"));
        assertEquals(1, ai.creates("W1"));
        assertEquals(new AiJson().readJobRequest(before.aiRequestJson()), ai.createRequests.get(0));
        assertEquals(List.of("REQ_W1"), ai.requestIds);

        SimulationRow after = row("W1");
        assertEquals("JOB_W1", after.aiJobId());
        assertEquals(DispatchState.POLLING, after.dispatchState());
        assertEquals(SimulationStatus.QUEUED, after.status());
        assertEquals(0, after.progress());
        assertNull(after.currentStep(), "QUEUED current_step rule undecided -> unchanged");
        assertEquals(0, after.attempts());
        assertNull(after.leaseUntil());
        double wait = secondsUntilNextAttempt("W1");
        assertTrue(wait > 1 && wait <= 2, "next poll ~2s: " + wait);
    }

    @Test
    @DisplayName("재기동 복구: ai_job_id가 있는 비종료 작업은 새 worker에서 I03 없이 I04부터")
    void restartResumesFromI04() {
        insertWithJob("W1", SimulationStatus.RUNNING, 40, SimulationStep.PREDICT);
        ai.onStatus = id -> status(id, "RUNNING", 50, step("DISPATCH", "COMPLETED"), step("PREDICT", "RUNNING"));

        assertEquals(JobOutcome.POLLED, worker().runOnce().outcomeOf("W1"));
        assertEquals(0, ai.creates("W1"));
        assertEquals(1, ai.statuses("JOB_W1"));
        assertEquals(List.of("REQ_W1"), ai.requestIds);
        assertEquals(50, row("W1").progress());
    }

    // ---------------- I04 상태 매핑 ----------------

    @Test
    @DisplayName("I04 QUEUED: Public QUEUED 그대로(updated_at 불변), 다음 폴링 예약")
    void i04QueuedKeepsState() {
        insertRunnable("W1", SimulationStatus.QUEUED, 0, null, null, null, DispatchState.POLLING, "JOB_W1");
        SimulationRow before = row("W1");
        ai.onStatus = id -> status(id, "QUEUED", 0);

        assertEquals(JobOutcome.POLLED, worker().runOnce().outcomeOf("W1"));
        SimulationRow after = row("W1");
        assertEquals(SimulationStatus.QUEUED, after.status());
        assertEquals(before.updatedAt(), after.updatedAt());
        assertNull(after.leaseUntil());
        assertEquals(0, after.attempts());
    }

    @Test
    @DisplayName("I04 RUNNING: Public RUNNING, AI의 진행 단계·진행률 반영, updated_at 갱신")
    void i04RunningUpdatesState() {
        insertRunnable("W1", SimulationStatus.QUEUED, 0, null, null, null, DispatchState.POLLING, "JOB_W1");
        SimulationRow before = row("W1");
        ai.onStatus = id -> status(id, "RUNNING", 40, step("DISPATCH", "COMPLETED"), step("PREDICT", "RUNNING"),
                step("SAVE_RESULT", "PENDING"));

        assertEquals(JobOutcome.POLLED, worker().runOnce().outcomeOf("W1"));
        SimulationRow after = row("W1");
        assertEquals(SimulationStatus.RUNNING, after.status());
        assertEquals(40, after.progress());
        assertEquals(SimulationStep.PREDICT, after.currentStep());
        assertEquals(DispatchState.POLLING, after.dispatchState());
        assertTrue(after.updatedAt().isAfter(before.updatedAt()));
    }

    @Test
    @DisplayName("I04 COMPLETED/FALLBACK: RUNNING + SAVE_RESULT + 99로 결과 저장 대기, Public 완료 전환·결과 행 없음")
    void i04CompletedWaitsForResult() {
        for (String aiStatus : List.of("COMPLETED", "FALLBACK")) {
            String id = "W_" + aiStatus;
            insertWithJob(id, SimulationStatus.RUNNING, 40, SimulationStep.PREDICT);
            ai.onStatus = jobId -> status(jobId, aiStatus, 100, step("DISPATCH", "COMPLETED"),
                    step("PREDICT", "COMPLETED"), step("SAVE_RESULT", "COMPLETED"));

            assertEquals(JobOutcome.WAITING_FOR_RESULT, worker().runOnce().outcomeOf(id));
            SimulationRow after = row(id);
            assertEquals(SimulationStatus.RUNNING, after.status());
            assertEquals(99, after.progress());
            assertEquals(SimulationStep.SAVE_RESULT, after.currentStep());
            assertTrue(results.findBySimulationId(id).isEmpty());

            makeDue(id);   // 다음 폴링도 같은 상태: 갱신 없이 대기만 이어 간다
            assertEquals(JobOutcome.WAITING_FOR_RESULT, worker().runOnce().outcomeOf(id));
            assertEquals(after.updatedAt(), row(id).updatedAt());
            assertEquals(SimulationStatus.RUNNING, row(id).status());
        }
    }

    @Test
    @DisplayName("정상 폴링을 여러 번 해도 attempts는 0, version만 오른다")
    void normalPollingKeepsAttempts() {
        insertWithJob("W1", SimulationStatus.RUNNING, 10, SimulationStep.PREDICT);
        int[] progress = {20, 30, 40};
        long lastVersion = row("W1").version();
        for (int p : progress) {
            ai.onStatus = id -> status(id, "RUNNING", p, step("PREDICT", "RUNNING"));
            assertEquals(JobOutcome.POLLED, worker().runOnce().outcomeOf("W1"));
            SimulationRow now = row("W1");
            assertEquals(0, now.attempts());
            assertEquals(p, now.progress());
            assertTrue(now.version() > lastVersion);
            lastVersion = now.version();
            makeDue("W1");
        }
    }

    // ---------------- 장애·재시도·deadline ----------------

    @Test
    @DisplayName("I04 일시 장애(retryable): 재시도 예약 2초 → 4초, attempts 1 → 2, Public 상태 그대로")
    void i04TransientFailureRetries() {
        insertWithJob("W1", SimulationStatus.RUNNING, 40, SimulationStep.PREDICT);
        ai.onStatus = id -> {
            throw new AiClientException(ApiErrorCode.AI_UNAVAILABLE, null, true, "connection refused", null);
        };

        assertEquals(JobOutcome.RETRY_SCHEDULED, worker().runOnce().outcomeOf("W1"));
        assertEquals(1, row("W1").attempts());
        double first = secondsUntilNextAttempt("W1");
        assertTrue(first > 1 && first <= 2, "~2s: " + first);

        makeDue("W1");
        assertEquals(JobOutcome.RETRY_SCHEDULED, worker().runOnce().outcomeOf("W1"));
        assertEquals(2, row("W1").attempts());
        double second = secondsUntilNextAttempt("W1");
        assertTrue(second > 3 && second <= 4, "~4s: " + second);
        assertEquals(SimulationStatus.RUNNING, row("W1").status());
        assertEquals(40, row("W1").progress());
    }

    @Test
    @DisplayName("I04 timeout(retryable AI_TIMEOUT)도 재시도 예약")
    void i04TimeoutRetries() {
        insertWithJob("W1", SimulationStatus.RUNNING, 40, SimulationStep.PREDICT);
        ai.onStatus = id -> {
            throw new AiClientException(ApiErrorCode.AI_TIMEOUT, null, true, "read timed out", null);
        };
        assertEquals(JobOutcome.RETRY_SCHEDULED, worker().runOnce().outcomeOf("W1"));
        assertEquals(1, row("W1").attempts());
    }

    @Test
    @DisplayName("deadline 초과: AI를 부르지 않고 FAILED+AI_TIMEOUT, 실패 단계는 진행 중 단계(PREDICT)·없으면 DISPATCH, progress 보존")
    void deadlineExceeded() {
        insertWithJob("W1", SimulationStatus.RUNNING, 40, SimulationStep.PREDICT);
        insertDispatchable("W2");
        setDeadline("W1", "-1 minute");
        setDeadline("W2", "-1 minute");

        TickResult r = worker().runOnce();
        assertEquals(JobOutcome.DEADLINE_FAILED, r.outcomeOf("W1"));
        assertEquals(JobOutcome.DEADLINE_FAILED, r.outcomeOf("W2"));
        assertEquals(0, ai.totalCalls());

        assertEquals(SimulationStatus.FAILED, row("W1").status());
        assertEquals("AI_TIMEOUT", errorCode("W1"));
        assertEquals(SimulationStep.PREDICT, row("W1").failedStep());
        assertEquals(40, row("W1").progress());
        assertEquals(SimulationStep.DISPATCH, row("W2").failedStep());
        assertEquals(0, row("W2").progress());
    }

    @Test
    @DisplayName("I03 timeout, 재전송 미허용(기본): 다시 보내지 않고 FAILED+AI_TIMEOUT(DISPATCH)")
    void i03TimeoutWithoutResend() {
        insertDispatchable("W1");
        ai.onCreate = r -> {
            throw new AiClientException(ApiErrorCode.AI_TIMEOUT, null, false, "read timed out", null);
        };
        assertEquals(JobOutcome.FAILED, worker().runOnce().outcomeOf("W1"));
        assertEquals(1, ai.creates("W1"));
        SimulationRow after = row("W1");
        assertEquals(SimulationStatus.FAILED, after.status());
        assertEquals("AI_TIMEOUT", errorCode("W1"));
        assertEquals(SimulationStep.DISPATCH, after.failedStep());
        assertNull(after.aiJobId());
    }

    @Test
    @DisplayName("I03 timeout, 재전송 허용(멱등 확인 후): 재시도 예약 뒤 같은 payload로 다시 보내 같은 Job을 받는다")
    void i03TimeoutWithResendAllowed() {
        insertDispatchable("W1");
        SimulationWorker w = worker(true, 4);
        ai.onCreate = r -> {
            throw new AiClientException(ApiErrorCode.AI_TIMEOUT, null, false, "read timed out", null);
        };
        assertEquals(JobOutcome.RETRY_SCHEDULED, w.runOnce().outcomeOf("W1"));
        assertEquals(1, row("W1").attempts());
        assertEquals(DispatchState.PENDING, row("W1").dispatchState());

        ai.onCreate = r -> new JobAccepted("JOB_W1", r.simulationId(), "ACCEPTED", r.dataSnapshotId(), r.modelVersion(), r.dataMode());
        makeDue("W1");
        assertEquals(JobOutcome.DISPATCHED, w.runOnce().outcomeOf("W1"));
        assertEquals(2, ai.creates("W1"));
        assertEquals(ai.createRequests.get(0), ai.createRequests.get(1), "same simulation_id and payload");
        assertEquals("JOB_W1", row("W1").aiJobId());
    }

    @Test
    @DisplayName("I03 응답 유실(이전 worker가 보낸 뒤 멈춤), 재전송 미허용: 다시 보내지 않고 deadline까지 대기 → FAILED+AI_TIMEOUT")
    void lostI03ResponseWaitsForDeadline() {
        insertDispatchable("W1");
        simulations.claim(1, LEASE);   // 이전 worker가 claim하고 I03를 보낸 뒤 죽었다고 가정
        expireLease("W1");

        assertEquals(JobOutcome.DISPATCH_DEFERRED, worker().runOnce().outcomeOf("W1"));
        assertEquals(0, ai.creates("W1"), "must not resend I03 while idempotency is unverified");
        assertEquals(1, row("W1").attempts());

        setDeadline("W1", "-1 minute");
        makeDue("W1");
        assertEquals(JobOutcome.DEADLINE_FAILED, worker().runOnce().outcomeOf("W1"));
        assertEquals("AI_TIMEOUT", errorCode("W1"));
        assertEquals(SimulationStep.DISPATCH, row("W1").failedStep());
        assertEquals(0, ai.creates("W1"));
    }

    @Test
    @DisplayName("I03 응답 유실, 재전송 허용: 같은 simulation_id·payload로 다시 보내 같은 ai_job_id 저장")
    void lostI03ResponseResentWhenAllowed() {
        insertDispatchable("W1");
        simulations.claim(1, LEASE);
        expireLease("W1");
        assertEquals(JobOutcome.DISPATCHED, worker(true, 4).runOnce().outcomeOf("W1"));
        assertEquals(1, ai.creates("W1"));
        assertEquals("JOB_W1", row("W1").aiJobId());
    }

    @Test
    @DisplayName("I04 AI_JOB_NOT_FOUND(B1 실제 전달값 code=AI_UNAVAILABLE, retryable=false): 재시도·새 Job 없이 즉시 FAILED, "
            + "error.code AI_UNAVAILABLE, 실패 단계 PREDICT")
    void jobNotFoundFails() {
        insertWithJob("W1", SimulationStatus.RUNNING, 30, SimulationStep.PREDICT);
        ai.onStatus = id -> {
            throw new AiClientException(ApiErrorCode.AI_UNAVAILABLE, "AI_JOB_NOT_FOUND", false, "I04 HTTP 404 AI_JOB_NOT_FOUND", null);
        };
        assertEquals(JobOutcome.FAILED, worker().runOnce().outcomeOf("W1"));
        SimulationRow after = row("W1");
        assertEquals(SimulationStatus.FAILED, after.status());
        assertEquals(DispatchState.DONE, after.dispatchState());
        assertEquals(0, after.attempts(), "not a retry");
        assertEquals(0, ai.creates("W1"), "no new job");
        assertEquals(1, ai.statuses("JOB_W1"));
        assertJsonEquals("{\"code\":\"AI_UNAVAILABLE\",\"message\":\"AI_UNAVAILABLE\",\"field\":null,\"details\":{},"
                + "\"request_id\":\"REQ_W1\"}", after.errorJson());
        assertEquals(SimulationStep.PREDICT, after.failedStep());
        assertEquals(30, after.progress());
        assertEquals("JOB_W1", after.aiJobId());

        makeDue("W1");
        assertTrue(worker().runOnce().jobs().isEmpty(), "terminal: no further I04");
        assertEquals(1, ai.statuses("JOB_W1"));
    }

    @Test
    @DisplayName("I04 FAILED: AI 오류 코드(계약 코드) 보존, AI가 알려 준 실패 단계, 마지막 progress 보존, error.request_id = 최초 요청")
    void aiFailedStatus() {
        insertWithJob("W1", SimulationStatus.RUNNING, 40, SimulationStep.PREDICT);
        ai.onStatus = id -> new JobStatus(id, "W1", "FAILED", 40,
                List.of(step("DISPATCH", "COMPLETED"), step("PREDICT", "FAILED"), step("SAVE_RESULT", "SKIPPED")),
                Map.of("code", "AI_UNAVAILABLE"));
        assertEquals(JobOutcome.FAILED, worker().runOnce().outcomeOf("W1"));
        SimulationRow after = row("W1");
        assertEquals(SimulationStatus.FAILED, after.status());
        assertEquals(DispatchState.DONE, after.dispatchState());
        assertEquals(SimulationStep.PREDICT, after.failedStep());
        assertEquals(40, after.progress());
        assertJsonEquals("{\"code\":\"AI_UNAVAILABLE\",\"message\":\"AI_UNAVAILABLE\",\"field\":null,\"details\":{},"
                + "\"request_id\":\"REQ_W1\"}", after.errorJson());
    }

    @Test
    @DisplayName("I04 UNSUPPORTED(허용 원인): UNSUPPORTED 종료(세부 검증은 SimulationWorkerUnsupportedIT)")
    void unsupportedTerminates() {
        insertWithJob("W1", SimulationStatus.RUNNING, 20, SimulationStep.PREDICT);
        ai.onStatus = id -> new JobStatus(id, "W1", "UNSUPPORTED", 20, List.of(), Map.of("code", "UNSUPPORTED_FACILITY"));
        assertEquals(JobOutcome.UNSUPPORTED, worker().runOnce().outcomeOf("W1"));
        assertEquals(SimulationStatus.UNSUPPORTED, row("W1").status());
    }

    @Test
    @DisplayName("I03 응답이 이 Simulation 것이 아니면 저장하지 않고 FAILED+AI_RESPONSE_INVALID")
    void invalidI03Response() {
        insertDispatchable("W1");
        ai.onCreate = r -> new JobAccepted("JOB_OTHER", "SIM_OTHER", "ACCEPTED", r.dataSnapshotId(), r.modelVersion(), r.dataMode());
        assertEquals(JobOutcome.FAILED, worker().runOnce().outcomeOf("W1"));
        assertEquals("AI_RESPONSE_INVALID", errorCode("W1"));
        assertNull(row("W1").aiJobId());
    }

    @Test
    @DisplayName("저장된 ai_request_jsonb가 I03 형식이 아니면 AI를 부르지 않고 FAILED+INTERNAL_ERROR")
    void unreadableStoredRequest() {
        insertQueued("W1");   // 기본 픽스처의 ai_request_jsonb는 I03 형식이 아니다
        assertEquals(JobOutcome.FAILED, worker().runOnce().outcomeOf("W1"));
        assertEquals(0, ai.creates("W1"));
        assertEquals("INTERNAL_ERROR", errorCode("W1"));
    }

    // ---------------- 소유권·종료·동시성 ----------------

    @Test
    @DisplayName("I03 호출 중 lease를 잃으면(다른 worker 재선점) 응답을 저장하지 않는다")
    void lateI03ResponseIgnoredAfterLeaseLoss() throws Exception {
        insertDispatchable("W1");
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ai.duringCall = () -> {
            inCall.countDown();
            await(release);
        };
        Future<TickResult> a = pool.submit(worker()::runOnce);
        assertTrue(inCall.await(20, TimeUnit.SECONDS));

        expireLease("W1");
        SimulationRow byB = simulations.claim(1, LEASE).get(0);   // 다른 worker가 선점
        release.countDown();

        assertEquals(JobOutcome.OWNERSHIP_LOST, a.get(30, TimeUnit.SECONDS).outcomeOf("W1"));
        SimulationRow after = row("W1");
        assertNull(after.aiJobId(), "late I03 response must not be saved");
        assertEquals(byB.version(), after.version());
        assertEquals(DispatchState.PENDING, after.dispatchState());
    }

    @Test
    @DisplayName("I04 호출 중 lease를 잃으면 늦은 RUNNING 응답으로 상태를 바꾸지 않는다")
    void lateI04ResponseIgnoredAfterLeaseLoss() throws Exception {
        insertWithJob("W1", SimulationStatus.RUNNING, 10, SimulationStep.PREDICT);
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ai.onStatus = id -> status(id, "RUNNING", 80, step("PREDICT", "RUNNING"));
        ai.duringCall = () -> {
            inCall.countDown();
            await(release);
        };
        Future<TickResult> a = pool.submit(worker()::runOnce);
        assertTrue(inCall.await(20, TimeUnit.SECONDS));
        expireLease("W1");
        SimulationRow byB = simulations.claim(1, LEASE).get(0);
        release.countDown();

        assertEquals(JobOutcome.OWNERSHIP_LOST, a.get(30, TimeUnit.SECONDS).outcomeOf("W1"));
        assertEquals(10, row("W1").progress());
        assertEquals(byB.version(), row("W1").version());
    }

    @Test
    @DisplayName("I04 응답이 오기 전에 작업이 종료(FAILED)됐으면 늦은 완료 응답이 종료 상태를 덮어쓰지 않는다")
    void lateResponseDoesNotOverwriteTerminal() throws Exception {
        insertWithJob("W1", SimulationStatus.RUNNING, 10, SimulationStep.PREDICT);
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ai.onStatus = id -> status(id, "COMPLETED", 100);
        ai.duringCall = () -> {
            inCall.countDown();
            await(release);
        };
        Future<TickResult> a = pool.submit(worker()::runOnce);
        assertTrue(inCall.await(20, TimeUnit.SECONDS));
        expireLease("W1");
        SimulationRow byB = simulations.claim(1, LEASE).get(0);
        setDeadline("W1", "-1 minute");
        assertTrue(simulations.failOnDeadline("W1", byB.version(), SimulationStep.PREDICT, "AI_TIMEOUT",
                java.time.Instant.now()).applied());
        release.countDown();

        assertEquals(JobOutcome.OWNERSHIP_LOST, a.get(30, TimeUnit.SECONDS).outcomeOf("W1"));
        assertEquals(SimulationStatus.FAILED, row("W1").status());
        assertEquals(10, row("W1").progress());
    }

    @Test
    @DisplayName("종료 작업(COMPLETED·FALLBACK·UNSUPPORTED·FAILED)은 claim·AI 호출 대상이 아니다")
    void terminalJobsNotReprocessed() {
        insertRunnable("C", SimulationStatus.COMPLETED, 100, null, null, null, DispatchState.DONE, "JOB_C");
        insertRunnable("F", SimulationStatus.FALLBACK, 100, null, null, null, DispatchState.DONE, "JOB_F");
        insertRunnable("U", SimulationStatus.UNSUPPORTED, 20, null, null, "{\"code\":\"UNSUPPORTED_FACILITY\"}", DispatchState.DONE, null);
        insertRunnable("X", SimulationStatus.FAILED, 55, null, SimulationStep.PREDICT, "{\"code\":\"AI_TIMEOUT\"}",
                DispatchState.DONE, "JOB_X");
        List<SimulationRow> before = List.of(row("C"), row("F"), row("U"), row("X"));

        assertTrue(worker().runOnce().jobs().isEmpty());
        assertEquals(0, ai.totalCalls());
        assertEquals(before, List.of(row("C"), row("F"), row("U"), row("X")));
    }

    @Test
    @DisplayName("AI 호출 중에는 worker가 DB 트랜잭션을 열고 있지 않다(스레드 트랜잭션 없음, idle in transaction 세션 없음)")
    void noTransactionHeldDuringAiCalls() {
        insertDispatchable("W1");
        insertWithJob("W2", SimulationStatus.RUNNING, 10, SimulationStep.PREDICT);
        List<String> violations = new CopyOnWriteArrayList<>();
        ai.duringCall = () -> {
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                violations.add("thread-bound transaction active");
            }
            Integer idleInTx = db.jdbc.getJdbcTemplate().queryForObject("""
                    SELECT count(*) FROM pg_stat_activity
                     WHERE datname = current_database() AND pid <> pg_backend_pid() AND state LIKE 'idle in transaction%'""",
                    Integer.class);
            if (idleInTx != null && idleInTx > 0) {
                violations.add(idleInTx + " session(s) idle in transaction");
            }
        };
        TickResult r = worker().runOnce();
        assertEquals(JobOutcome.DISPATCHED, r.outcomeOf("W1"));
        assertEquals(JobOutcome.POLLED, r.outcomeOf("W2"));
        assertEquals(2, ai.totalCalls());
        assertEquals(List.of(), violations);
    }

    @Test
    @DisplayName("한 tick은 maxConcurrentJobs건까지만 claim, 같은 인스턴스의 tick 중첩은 건너뛴다")
    void concurrencyLimitAndNoOverlap() throws Exception {
        for (int i = 1; i <= 5; i++) {
            insertDispatchable("W" + i);
        }
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ai.duringCall = () -> {
            inCall.countDown();
            await(release);
        };
        SimulationWorker w = worker(false, 2, Duration.ofMinutes(5));   // 접수한 작업이 시험 중 다시 claim되지 않게
        Future<TickResult> first = pool.submit(w::runOnce);
        assertTrue(inCall.await(20, TimeUnit.SECONDS));

        assertTrue(w.runOnce().skipped(), "overlapping tick must be skipped");
        release.countDown();
        assertEquals(2, first.get(30, TimeUnit.SECONDS).jobs().size());

        ai.duringCall = () -> { };
        assertEquals(2, w.runOnce().jobs().size());
        assertEquals(1, w.runOnce().jobs().size());
        assertEquals(0, w.runOnce().jobs().size());
        for (int i = 1; i <= 5; i++) {
            assertEquals(1, ai.creates("W" + i));
        }
    }

    @Test
    @DisplayName("worker 3개가 동시에 tick: 작업 12건 모두 I03가 정확히 한 번, 모두 POLLING")
    void multipleWorkersDispatchEachJobOnce() throws Exception {
        for (int i = 0; i < 12; i++) {
            insertDispatchable(String.format("M%02d", i));
        }
        List<SimulationWorker> three = List.of(worker(false, 2), worker(false, 2), worker(false, 2));
        for (int round = 0; round < 10; round++) {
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
                t.get(60, TimeUnit.SECONDS);
            }
        }
        for (int i = 0; i < 12; i++) {
            String id = String.format("M%02d", i);
            assertEquals(1, ai.creates(id), id);
            assertEquals(DispatchState.POLLING, row(id).dispatchState(), id);
            assertEquals("JOB_" + id, row(id).aiJobId(), id);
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
