package com.whatif.simulation.persistence.jdbc;

import com.whatif.aiclient.dto.AiDtos.JobAccepted;
import com.whatif.aiclient.stub.EnvelopeAiResultValidator;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.RetryBackoff;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.SimulationRow;
import com.whatif.simulation.worker.AiJson;
import com.whatif.simulation.worker.JobOutcome;
import com.whatif.simulation.worker.SimulationWorker;
import com.whatif.simulation.worker.TickResult;
import com.whatif.simulation.worker.WorkerDependencies;
import com.whatif.simulation.worker.WorkerSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.whatif.simulation.persistence.jdbc.ScriptedAiClient.status;
import static com.whatif.simulation.persistence.jdbc.ScriptedAiClient.step;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 5D: 애플리케이션 시계가 DB 시계와 어긋날 때 deadline·lease 판정과 updated_at 기록. 판정 기준은 DB now()다.
 * 실제 PostgreSQL + ScriptedAiClient(MOCK/Stub). 앱 시계는 Clock.offset으로 흉내 낸다.
 */
class SimulationWorkerClockIT extends JdbcQueueTestSupport {

    private static final String SNAPSHOT = "mock_20261014_v1";
    private static final String MODEL = "mock_fixture_1.3";
    private static final Duration SKEW = Duration.ofMinutes(10);

    private final ScriptedAiClient ai = new ScriptedAiClient();
    private final List<SimulationWorker> workers = new ArrayList<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(2);

    @AfterEach
    void closeWorkers() throws InterruptedException {
        pool.shutdownNow();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        workers.forEach(SimulationWorker::close);
    }

    private SimulationWorker worker(Clock clock) {
        SimulationWorker w = new SimulationWorker(
                new WorkerDependencies(new JdbcSimulationRepository(db.jdbc), new JdbcPlanRepository(db.jdbc),
                        new JdbcSimulationResultRepository(db.jdbc), ai, new EnvelopeAiResultValidator(), db.tx),
                new WorkerSettings(2, LEASE, Duration.ofSeconds(2), RetryBackoff.contractDefault(), false), clock);
        workers.add(w);
        return w;
    }

    private static Clock ahead() {
        return Clock.offset(Clock.systemUTC(), SKEW);
    }

    private static Clock behind() {
        return Clock.offset(Clock.systemUTC(), SKEW.negated());
    }

    private void insertDispatchable(String id) {
        insertQueued(id);
        db.jdbc.getJdbcTemplate().update("""
                UPDATE simulation SET ai_request_jsonb = CAST(? AS jsonb), data_snapshot_id = ?, model_version = ?
                 WHERE simulation_id = ?""", aiRequestJson(id), SNAPSHOT, MODEL, id);
    }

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

    private void acceptJobs() {
        ai.onCreate = r -> new JobAccepted("JOB_" + r.simulationId(), r.simulationId(), "ACCEPTED", r.dataSnapshotId(),
                r.modelVersion(), r.dataMode());
    }

    @Test
    @DisplayName("앱 시계가 DB보다 빠름: 앱은 deadline이 지났다고 보지만 DB 기준 전이면 종료하지 않고 I03를 보낸다")
    void appClockAheadDoesNotFailEarly() {
        insertDispatchable("C1");
        setDeadline("C1", "3 minutes");   // DB 기준 3분 남음, 앱(+10분) 기준으로는 이미 지남
        acceptJobs();

        assertEquals(JobOutcome.DISPATCHED, worker(ahead()).runOnce().outcomeOf("C1"));
        assertEquals(1, ai.creates("C1"));
        assertEquals(SimulationStatus.QUEUED, row("C1").status());
        assertEquals("JOB_C1", row("C1").aiJobId());
    }

    @Test
    @DisplayName("앱 시계가 DB보다 느림 + DB 기준 deadline 지남: I03를 보내지 않고 FAILED+AI_TIMEOUT(DISPATCH), updated_at ≥ created_at")
    void appClockBehindDoesNotSendI03AfterDbDeadline() {
        insertDispatchable("C2");
        setDeadline("C2", "-1 second");   // DB 기준 지남, 앱(-10분) 기준으로는 아직 전
        acceptJobs();

        assertEquals(JobOutcome.DEADLINE_FAILED, worker(behind()).runOnce().outcomeOf("C2"));
        assertEquals(0, ai.creates("C2"), "no I03 after the DB deadline");
        SimulationRow after = row("C2");
        assertEquals(SimulationStatus.FAILED, after.status());
        assertEquals("AI_TIMEOUT", new AiJson().errorCode(after.errorJson()));
        assertEquals(SimulationStep.DISPATCH, after.failedStep());
        assertFalse(after.updatedAt().isBefore(after.createdAt()));
    }

    @Test
    @DisplayName("앱 시계가 느린 인스턴스의 상태 갱신: CHECK(updated_at ≥ created_at) 위반 없이 반영되고 updated_at은 뒤로 가지 않음")
    void appClockBehindStateUpdateKeepsTimestampsValid() {
        insertWithJob("C3", SimulationStatus.RUNNING, 10, SimulationStep.PREDICT);
        Instant before = row("C3").updatedAt();
        ai.onStatus = id -> status(id, "RUNNING", 60, step("PREDICT", "RUNNING"));

        assertEquals(JobOutcome.POLLED, worker(behind()).runOnce().outcomeOf("C3"));
        SimulationRow after = row("C3");
        assertEquals(60, after.progress());
        assertFalse(after.updatedAt().isBefore(before), "updated_at must not go backwards");
        assertFalse(after.updatedAt().isBefore(after.createdAt()));
    }

    @Test
    @DisplayName("앱 시계가 느린 인스턴스의 deadline 종료: FAILED+AI_TIMEOUT이 저장된다(종료 불가로 RUNNING에 남지 않음)")
    void appClockBehindDeadlineFailureIsStored() {
        insertWithJob("C4", SimulationStatus.RUNNING, 30, SimulationStep.PREDICT);
        setDeadline("C4", "-1 second");
        // 앱 시계로는 deadline 전이라 I04를 부른다(읽기 전용). 이후 예약은 DB 기준 deadline에 걸려 종료된다.
        ai.onStatus = id -> status(id, "RUNNING", 30, step("PREDICT", "RUNNING"));

        assertEquals(JobOutcome.DEADLINE_FAILED, worker(behind()).runOnce().outcomeOf("C4"));
        SimulationRow after = row("C4");
        assertEquals(SimulationStatus.FAILED, after.status());
        assertEquals("AI_TIMEOUT", new AiJson().errorCode(after.errorJson()));
        assertEquals(30, after.progress());
        assertFalse(after.updatedAt().isBefore(after.createdAt()));
    }

    @Test
    @DisplayName("deadline 직전 claim: I03 중 deadline이 지나면 받은 ai_job_id는 저장하되 재전송 없이 FAILED+AI_TIMEOUT")
    void claimJustBeforeDeadline() throws Exception {
        insertDispatchable("C5");
        setDeadline("C5", "1 minute");
        acceptJobs();
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ai.duringCall = () -> {
            inCall.countDown();
            await(release);
        };
        Future<TickResult> a = pool.submit(worker(Clock.systemUTC())::runOnce);
        assertTrue(inCall.await(20, TimeUnit.SECONDS));
        setDeadline("C5", "-1 second");
        release.countDown();

        assertEquals(JobOutcome.DEADLINE_FAILED, a.get(30, TimeUnit.SECONDS).outcomeOf("C5"));
        assertEquals(1, ai.creates("C5"));
        SimulationRow after = row("C5");
        assertEquals(SimulationStatus.FAILED, after.status());
        assertEquals("AI_TIMEOUT", new AiJson().errorCode(after.errorJson()));
        assertEquals("JOB_C5", after.aiJobId(), "the AI job id is kept for tracing");

        ai.duringCall = () -> { };
        setNextAttemptAt("C5", "-1 second");
        assertTrue(worker(Clock.systemUTC()).runOnce().jobs().isEmpty());
        assertEquals(1, ai.creates("C5"), "never resent");
    }

    @Test
    @DisplayName("저장소: 과거 시각으로 상태를 바꿔도 updated_at은 기존 값 이상(갱신·deadline 종료·완료·UNSUPPORTED 모두)")
    void repositoryKeepsUpdatedAtMonotonic() {
        Instant old = Instant.now().minus(Duration.ofHours(1));

        insertPolling("R1", "JOB_R1");
        SimulationRow c1 = simulations.claim(1, LEASE).get(0);
        Instant prev = c1.updatedAt();
        SimulationRow r1 = simulations.updateOwnedState("R1", c1.version(),
                new com.whatif.simulation.persistence.SimulationStateChange(
                        new com.whatif.simulation.domain.simulation.SimulationState(SimulationStatus.RUNNING, 50,
                                SimulationStep.PREDICT, null), null, DispatchState.POLLING, null, old)).orElseThrow();
        assertEquals(prev, r1.updatedAt());

        insertPolling("R2", "JOB_R2");
        SimulationRow c2 = simulations.claim(1, LEASE).get(0);
        setDeadline("R2", "-1 second");
        assertTrue(simulations.failOnDeadline("R2", c2.version(), SimulationStep.PREDICT, "AI_TIMEOUT", old).applied());
        assertEquals(c2.updatedAt(), row("R2").updatedAt());

        insertPolling("R3", "JOB_R3");
        SimulationRow c3 = simulations.claim(1, LEASE).get(0);
        assertTrue(simulations.finishUnsupported("R3", c3.version(), null, null, old).applied());
        assertEquals(c3.updatedAt(), row("R3").updatedAt());

        insertWithJob("R4", SimulationStatus.RUNNING, 99, SimulationStep.SAVE_RESULT);
        SimulationRow c4 = simulations.claim(1, LEASE).get(0);
        assertTrue(simulations.completeOwned("R4", c4.version(), SimulationStatus.COMPLETED, old).applied());
        assertEquals(c4.updatedAt(), row("R4").updatedAt());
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
