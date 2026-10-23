package com.whatif.simulation.persistence.jdbc;

import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.RetryBackoff;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.QueueUpdateResult;
import com.whatif.simulation.persistence.QueueUpdateResult.Outcome;
import com.whatif.simulation.persistence.SimulationRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 실패 재시도 예약·정상 폴링 예약·deadline 종료 (한 세션씩). 다중 세션 경쟁은 JdbcWorkerSchedulingConcurrencyIT. */
class JdbcWorkerSchedulingIT extends JdbcQueueTestSupport {

    private static final RetryBackoff BACKOFF = RetryBackoff.contractDefault();
    private static final String TIMEOUT_MESSAGE = "서버 작업 대기시간 초과";   // examples/23_status_failed.json

    // ---------- 실패 후 재시도 ----------

    @Test
    @DisplayName("재시도 백오프: 2 → 4 → 8 → 10 → 10초(DB 시계), 예약마다 attempts +1, lease 반납, version +1")
    void retryBackoffSequence() {
        insertQueued("Q1");
        int[] expectedSeconds = {2, 4, 8, 10, 10};
        for (int i = 0; i < expectedSeconds.length; i++) {
            SimulationRow owned = simulations.claim(1, LEASE).get(0);
            assertEquals(i, owned.attempts());

            QueueUpdateResult r = simulations.scheduleRetry(owned, BACKOFF);
            assertEquals(Outcome.APPLIED, r.outcome());
            SimulationRow s = r.row();
            assertEquals(i + 1, s.attempts());
            assertEquals(owned.version() + 1, s.version());
            assertNull(s.leaseUntil());
            double wait = secondsUntilNextAttempt("Q1");
            assertTrue(wait > expectedSeconds[i] - 1 && wait <= expectedSeconds[i],
                    "retry " + (i + 1) + ": expected ~" + expectedSeconds[i] + "s but was " + wait);

            setNextAttemptAt("Q1", "-1 second");   // 대기 시간이 지난 것으로 만들고 다음 실패를 흉내 낸다
        }
    }

    @Test
    @DisplayName("재시도 예약은 Public 상태·progress·단계·dispatch·ai_job_id·updated_at을 바꾸지 않는다(I04 일시 장애)")
    void retryKeepsPublicStateAndJob() {
        SimulationRow inserted = insertPolling("P1", "JOB_1");
        SimulationRow owned = simulations.claim(1, LEASE).get(0);
        SimulationRow s = simulations.scheduleRetry(owned, BACKOFF).row();

        assertEquals(SimulationStatus.RUNNING, s.status());
        assertEquals(40, s.progress());
        assertEquals(SimulationStep.PREDICT, s.currentStep());
        assertEquals(DispatchState.POLLING, s.dispatchState());
        assertEquals("JOB_1", s.aiJobId());
        assertNull(s.errorJson());
        assertEquals(inserted.updatedAt(), s.updatedAt());
    }

    @Test
    @DisplayName("재시도 예정 시각 전에는 claim 불가, 지나면 claim 가능(실제 시간, 300ms 백오프)")
    void retryDueTimeRespectedInRealTime() throws InterruptedException {
        insertQueued("Q1");
        RetryBackoff fast = new RetryBackoff(Duration.ofMillis(300), Duration.ofMillis(300));
        assertTrue(simulations.scheduleRetry(simulations.claim(1, LEASE).get(0), fast).applied());

        assertTrue(simulations.claim(10, LEASE).isEmpty(), "before next_attempt_at");
        Thread.sleep(600);
        SimulationRow again = simulations.claim(10, LEASE).get(0);
        assertEquals(1, again.attempts(), "claim after a retry does not add another attempt");
    }

    // ---------- 정상 폴링 ----------

    @Test
    @DisplayName("정상 폴링 예약: attempts 유지, lease 반납, version +1, ai_job_id·POLLING·상태·progress 유지, 다음 시각 = now()+delay")
    void pollKeepsAttemptsAndReleasesLease() {
        SimulationRow inserted = insertPolling("P1", "JOB_1");
        setAttempts("P1", 2);
        SimulationRow owned = simulations.claim(1, LEASE).get(0);

        QueueUpdateResult r = simulations.schedulePoll("P1", owned.version(), Duration.ofSeconds(2));
        assertEquals(Outcome.APPLIED, r.outcome());
        SimulationRow s = r.row();
        assertEquals(2, s.attempts());
        assertNull(s.leaseUntil());
        assertEquals(owned.version() + 1, s.version());
        assertEquals("JOB_1", s.aiJobId());
        assertEquals(DispatchState.POLLING, s.dispatchState());
        assertEquals(SimulationStatus.RUNNING, s.status());
        assertEquals(40, s.progress());
        assertEquals(SimulationStep.PREDICT, s.currentStep());
        assertEquals(inserted.updatedAt(), s.updatedAt());
        double wait = secondsUntilNextAttempt("P1");
        assertTrue(wait > 1 && wait <= 2, "poll delay ~2s but was " + wait);
    }

    @Test
    @DisplayName("다음 폴링 시각 전에는 claim 불가, 지나면 다른 worker가 claim(실제 시간, 400ms)")
    void pollDueTimeRespectedInRealTime() throws InterruptedException {
        insertPolling("P1", "JOB_1");
        SimulationRow owned = simulations.claim(1, LEASE).get(0);
        assertTrue(simulations.schedulePoll("P1", owned.version(), Duration.ofMillis(400)).applied());

        assertTrue(simulations.claim(10, LEASE).isEmpty(), "before next poll");
        Thread.sleep(700);
        SimulationRow next = simulations.claim(10, LEASE).get(0);
        assertEquals(owned.version() + 2, next.version());
        assertEquals(0, next.attempts());
        assertEquals("JOB_1", next.aiJobId());
    }

    @Test
    @DisplayName("폴링 예약은 POLLING에서만: PENDING 소유자가 부르면 IllegalStateException, 행 변경 없음")
    void pollRequiresPolling() {
        insertQueued("Q1");
        SimulationRow owned = simulations.claim(1, LEASE).get(0);
        assertThrows(IllegalStateException.class, () -> simulations.schedulePoll("Q1", owned.version(), Duration.ofSeconds(2)));
        assertEquals(owned, simulations.findById("Q1").orElseThrow());
    }

    // ---------- deadline 상한 ----------

    @Test
    @DisplayName("deadline이 상한: 백오프·폴링 간격이 deadline을 넘으면 next_attempt_at = deadline_at")
    void nextAttemptCappedAtDeadline() {
        insertQueued("Q1");
        setAttempts("Q1", 3);   // 다음 백오프 10초
        setDeadline("Q1", "5 seconds");   // 백오프 10초 > 남은 5초
        SimulationRow retried = simulations.scheduleRetry(simulations.claim(1, LEASE).get(0), BACKOFF).row();
        assertEquals(retried.deadlineAt(), retried.nextAttemptAt());

        insertPolling("P1", "JOB_1");
        setDeadline("P1", "5 seconds");   // 폴링 간격 10초 > 남은 5초
        SimulationRow ownedPoll = simulations.claim(10, LEASE).stream()
                .filter(r -> r.simulationId().equals("P1")).findFirst().orElseThrow();
        SimulationRow polled = simulations.schedulePoll("P1", ownedPoll.version(), Duration.ofSeconds(10)).row();
        assertEquals(polled.deadlineAt(), polled.nextAttemptAt());
    }

    @Test
    @DisplayName("deadline이 지나면 재시도·폴링 예약 안 함(DEADLINE_REACHED), 행은 그대로(attempts·version·lease)")
    void schedulingBlockedAfterDeadline() {
        insertPolling("P1", "JOB_1");
        SimulationRow owned = simulations.claim(1, LEASE).get(0);
        setDeadline("P1", "-1 second");

        assertEquals(Outcome.DEADLINE_REACHED, simulations.scheduleRetry(owned, BACKOFF).outcome());
        assertEquals(Outcome.DEADLINE_REACHED, simulations.schedulePoll("P1", owned.version(), Duration.ofSeconds(2)).outcome());
        SimulationRow after = simulations.findById("P1").orElseThrow();
        assertEquals(owned.version(), after.version());
        assertEquals(owned.attempts(), after.attempts());
        assertEquals(owned.leaseUntil(), after.leaseUntil());
    }

    // ---------- deadline 종료 ----------

    @Test
    @DisplayName("deadline 초과 종료: FAILED+AI_TIMEOUT(request_id 보존), PREDICT 실패, progress 40 보존, DONE, lease 해제, ai_job_id 유지")
    void failOnDeadline() {
        insertPolling("P1", "JOB_1");
        SimulationRow owned = simulations.claim(1, LEASE).get(0);
        setDeadline("P1", "-1 second");
        Instant now = Instant.now();

        QueueUpdateResult r = simulations.failOnDeadline("P1", owned.version(), SimulationStep.PREDICT, TIMEOUT_MESSAGE, now);
        assertEquals(Outcome.APPLIED, r.outcome());
        SimulationRow f = r.row();
        assertEquals(SimulationStatus.FAILED, f.status());
        assertEquals(40, f.progress());
        assertNull(f.currentStep());
        assertEquals(SimulationStep.PREDICT, f.failedStep());
        assertEquals(DispatchState.DONE, f.dispatchState());
        assertNull(f.leaseUntil());
        assertEquals("JOB_1", f.aiJobId());
        assertEquals(owned.version() + 1, f.version());
        assertEquals(owned.attempts(), f.attempts());
        assertEquals(JdbcValues.toDbPrecision(now), f.updatedAt());
        assertJsonEquals("{\"code\":\"AI_TIMEOUT\",\"message\":\"" + TIMEOUT_MESSAGE
                + "\",\"field\":null,\"details\":{},\"request_id\":\"REQ_P1\"}", f.errorJson());
        assertTrue(simulations.claim(10, LEASE).isEmpty(), "terminal");
    }

    @Test
    @DisplayName("deadline 종료의 실패 단계는 호출자가 정한다: QUEUED(current_step 없음) → DISPATCH, progress 0 보존")
    void failQueuedWithCallerChosenStep() {
        insertQueued("Q1");
        SimulationRow owned = simulations.claim(1, LEASE).get(0);
        setDeadline("Q1", "-1 second");
        SimulationRow f = simulations.failOnDeadline("Q1", owned.version(), SimulationStep.DISPATCH, TIMEOUT_MESSAGE,
                Instant.now()).row();
        assertEquals(SimulationStep.DISPATCH, f.failedStep());
        assertEquals(0, f.progress());
        assertNull(f.aiJobId());
    }

    @Test
    @DisplayName("deadline 전에는 종료하지 않는다(DEADLINE_NOT_REACHED), 행 그대로")
    void failBeforeDeadlineRefused() {
        insertQueued("Q1");
        SimulationRow owned = simulations.claim(1, LEASE).get(0);
        assertEquals(Outcome.DEADLINE_NOT_REACHED, simulations.failOnDeadline("Q1", owned.version(), SimulationStep.DISPATCH,
                TIMEOUT_MESSAGE, Instant.now()).outcome());
        assertEquals(owned, simulations.findById("Q1").orElseThrow());
    }

    @Test
    @DisplayName("소유자 없는 만료 작업 복구: 죽은 worker의 lease가 끝나면 claim(SKIP LOCKED)으로 선점한 뒤 deadline 종료")
    void recoverUnownedExpiredJob() {
        insertPolling("P1", "JOB_1");
        SimulationRow dead = simulations.claim(1, LEASE).get(0);   // 이 worker는 이후 아무것도 하지 않는다
        setDeadline("P1", "-1 second");
        assertTrue(simulations.claim(10, LEASE).isEmpty(), "dead worker's lease still valid");
        expireLease("P1");

        SimulationRow recovered = simulations.claim(10, LEASE).get(0);
        assertEquals(dead.version() + 1, recovered.version());
        QueueUpdateResult r = simulations.failOnDeadline("P1", recovered.version(), SimulationStep.PREDICT, TIMEOUT_MESSAGE,
                Instant.now());
        assertEquals(Outcome.APPLIED, r.outcome());
        assertEquals(Outcome.NOT_OWNED, simulations.failOnDeadline("P1", dead.version(), SimulationStep.PREDICT,
                TIMEOUT_MESSAGE, Instant.now()).outcome(), "dead worker cannot act later");
    }

    // ---------- 소유권·종료 불변 ----------

    @Test
    @DisplayName("소유권 상실: 재선점된 worker와 lease가 만료된 worker는 재시도·폴링·종료 모두 NOT_OWNED")
    void ownershipLostWorkerBlocked() {
        insertPolling("P1", "JOB_1");
        SimulationRow a = simulations.claim(1, LEASE).get(0);
        expireLease("P1");
        simulations.claim(1, LEASE);   // worker B
        setDeadline("P1", "-1 second");
        SimulationRow b = simulations.findById("P1").orElseThrow();   // deadline 조정 후 B 소유 상태

        assertEquals(Outcome.NOT_OWNED, simulations.scheduleRetry(a, BACKOFF).outcome());
        assertEquals(Outcome.NOT_OWNED, simulations.schedulePoll("P1", a.version(), Duration.ofSeconds(2)).outcome());
        assertEquals(Outcome.NOT_OWNED, simulations.failOnDeadline("P1", a.version(), SimulationStep.PREDICT,
                TIMEOUT_MESSAGE, Instant.now()).outcome());
        assertEquals(b, simulations.findById("P1").orElseThrow(), "B's state untouched");

        expireLease("P1");   // B도 lease 만료(아무도 재선점 안 함)
        assertEquals(Outcome.NOT_OWNED, simulations.scheduleRetry(b, BACKOFF).outcome());
        assertEquals(Outcome.NOT_OWNED, simulations.failOnDeadline("P1", b.version(), SimulationStep.PREDICT,
                TIMEOUT_MESSAGE, Instant.now()).outcome());
    }

    @Test
    @DisplayName("종료 작업 불변: COMPLETED·FALLBACK·UNSUPPORTED·FAILED는 lease·deadline과 무관하게 예약·종료 모두 NOT_OWNED")
    void terminalJobsImmutable() {
        insertRunnable("C", SimulationStatus.COMPLETED, 100, null, null, null, DispatchState.DONE, "JOB_C");
        insertRunnable("F", SimulationStatus.FALLBACK, 100, null, null, null, DispatchState.DONE, "JOB_F");
        insertRunnable("U", SimulationStatus.UNSUPPORTED, 20, null, null, "{\"code\":\"UNSUPPORTED\"}", DispatchState.DONE, null);
        insertRunnable("X", SimulationStatus.FAILED, 55, null, SimulationStep.PREDICT, "{\"code\":\"AI_UNAVAILABLE\"}",
                DispatchState.DONE, "JOB_X");
        // 상태 조건만 시험하려고 lease는 유효하게, deadline은 지난 것으로 둔다(완료 작업을 FAILED로 바꾸면 안 됨).
        db.jdbc.getJdbcTemplate().update("UPDATE simulation SET lease_until = now() + interval '1 minute', deadline_at = now() - interval '1 second'");

        for (String id : List.of("C", "F", "U", "X")) {
            SimulationRow before = simulations.findById(id).orElseThrow();
            assertEquals(Outcome.NOT_OWNED, simulations.scheduleRetry(before, BACKOFF).outcome(), id);
            assertEquals(Outcome.NOT_OWNED, simulations.schedulePoll(id, before.version(), Duration.ofSeconds(2)).outcome(), id);
            assertEquals(Outcome.NOT_OWNED, simulations.failOnDeadline(id, before.version(), SimulationStep.SAVE_RESULT,
                    TIMEOUT_MESSAGE, Instant.now()).outcome(), id);
            assertEquals(before, simulations.findById(id).orElseThrow(), id + " unchanged");
        }
    }

    @Test
    @DisplayName("잘못된 인자: 폴링 간격 0, 종료 메시지 공백, 실패 단계 null")
    void invalidArguments() {
        assertThrows(IllegalArgumentException.class, () -> simulations.schedulePoll("Q1", 1, Duration.ZERO));
        assertThrows(IllegalArgumentException.class,
                () -> simulations.failOnDeadline("Q1", 1, SimulationStep.DISPATCH, " ", Instant.now()));
        assertThrows(NullPointerException.class,
                () -> simulations.failOnDeadline("Q1", 1, null, TIMEOUT_MESSAGE, Instant.now()));
    }
}
