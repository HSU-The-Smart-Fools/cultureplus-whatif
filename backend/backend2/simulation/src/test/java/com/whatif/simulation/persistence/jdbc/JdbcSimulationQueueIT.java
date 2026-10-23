package com.whatif.simulation.persistence.jdbc;

import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.SimulationState;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.SimulationRow;
import com.whatif.simulation.persistence.SimulationStateChange;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** claim·lease·소유자 갱신 규칙 (한 세션씩 순서대로). 다중 세션 경쟁은 JdbcSimulationQueueConcurrencyIT. */
class JdbcSimulationQueueIT extends JdbcQueueTestSupport {

    @Test
    @DisplayName("QUEUED claim: lease = DB now()+30s, version +1, attempts·상태·dispatch·updated_at 그대로")
    void claimQueued() {
        SimulationRow inserted = insertQueued("Q1");

        List<SimulationRow> claimed = simulations.claim(10, LEASE);
        assertEquals(1, claimed.size());
        SimulationRow c = claimed.get(0);
        assertEquals("Q1", c.simulationId());
        assertEquals(0, c.attempts(), "claim is not a retry");
        assertEquals(1L, c.version());
        assertNotNull(c.leaseUntil());
        assertEquals(SimulationStatus.QUEUED, c.status());
        assertEquals(DispatchState.PENDING, c.dispatchState());
        assertNull(c.aiJobId());
        assertEquals(inserted.updatedAt(), c.updatedAt());
        assertEquals(c, simulations.findById("Q1").orElseThrow(), "RETURNING equals stored row");

        Boolean leaseFromDbClock = db.jdbc.getJdbcTemplate().queryForObject(
                "SELECT lease_until - now() BETWEEN interval '29 seconds' AND interval '30 seconds' FROM simulation",
                Boolean.class);
        assertTrue(Boolean.TRUE.equals(leaseFromDbClock), "lease_until must be DB now() + 30s");
    }

    @Test
    @DisplayName("대상 없음: 빈 테이블, 그리고 lease 보유·재시도 대기·종료 행만 있을 때 빈 결과")
    void emptyWhenNothingClaimable() {
        assertTrue(simulations.claim(10, LEASE).isEmpty());

        insertQueued("HELD");
        assertEquals(1, simulations.claim(10, LEASE).size());
        insertQueued("LATER");
        setNextAttemptAt("LATER", "1 hour");
        insertRunnable("DONE1", SimulationStatus.COMPLETED, 100, null, null, null, DispatchState.DONE, "JOB_D1");
        assertTrue(simulations.claim(10, LEASE).isEmpty());
    }

    @Test
    @DisplayName("lease 만료 전에는 다시 claim되지 않는다")
    void noReclaimWhileLeaseValid() {
        insertQueued("Q1");
        assertEquals(1, simulations.claim(10, LEASE).size());
        assertTrue(simulations.claim(10, LEASE).isEmpty());
        assertEquals(1L, simulations.findById("Q1").orElseThrow().version(), "second claim changed nothing");
    }

    @Test
    @DisplayName("lease 만료 후 재선점(실제 시간 경과, DB 시계): version 2, attempts는 그대로(재선점은 재시도가 아님)")
    void reclaimAfterLeaseExpiresInRealTime() throws InterruptedException {
        insertQueued("Q1");
        setAttempts("Q1", 2);   // 이전에 재시도 예약이 2번 있었던 작업: 0이 아닌 값이 보존되는지 본다
        assertEquals(1, simulations.claim(10, Duration.ofMillis(300)).size());
        assertTrue(simulations.claim(10, LEASE).isEmpty(), "lease still valid");
        Thread.sleep(700);

        List<SimulationRow> again = simulations.claim(10, LEASE);
        assertEquals(1, again.size());
        assertEquals(2, again.get(0).attempts());
        assertEquals(2L, again.get(0).version());
    }

    @Test
    @DisplayName("정상 폴링 주기(claim → lease 연장 → I04 진행 갱신 → lease 만료 → 재선점)는 version만 올리고 attempts는 그대로")
    void pollingCycleKeepsAttempts() {
        insertPolling("P1", "JOB_1");
        setAttempts("P1", 1);

        SimulationRow claimed = simulations.claim(1, LEASE).get(0);
        SimulationRow renewed = simulations.renewLease("P1", claimed.version(), LEASE).orElseThrow();
        SimulationRow progressed = simulations.updateOwnedState("P1", renewed.version(),
                running(SimulationStep.PREDICT, 60, DispatchState.POLLING, null)).orElseThrow();
        expireLease("P1");
        SimulationRow reclaimed = simulations.claim(1, LEASE).get(0);

        assertEquals(List.of(1L, 2L, 3L, 4L),
                List.of(claimed.version(), renewed.version(), progressed.version(), reclaimed.version()));
        for (SimulationRow r : List.of(claimed, renewed, progressed, reclaimed)) {
            assertEquals(1, r.attempts(), "attempts must not change at version " + r.version());
        }
        assertEquals("JOB_1", reclaimed.aiJobId());
    }

    @Test
    @DisplayName("재선점 후 이전 worker의 version으로는 갱신·lease 연장 불가, 새 소유자는 가능")
    void lateWorkerBlockedAfterReclaim() {
        insertQueued("Q1");
        long workerA = simulations.claim(1, LEASE).get(0).version();   // 1
        expireLease("Q1");
        long workerB = simulations.claim(1, LEASE).get(0).version();   // 2

        assertTrue(simulations.updateOwnedState("Q1", workerA,
                running(SimulationStep.DISPATCH, 10, DispatchState.PENDING, null)).isEmpty());
        assertTrue(simulations.renewLease("Q1", workerA, LEASE).isEmpty());
        assertTrue(simulations.updateOwnedState("Q1", workerA, failed(SimulationStep.DISPATCH, 0)).isEmpty());

        SimulationRow byB = simulations.updateOwnedState("Q1", workerB,
                running(SimulationStep.PREDICT, 30, DispatchState.POLLING, "JOB_B")).orElseThrow();
        assertEquals(3L, byB.version());
        assertEquals(SimulationStatus.RUNNING, byB.status());
        assertEquals("JOB_B", byB.aiJobId());
        assertEquals(byB, simulations.findById("Q1").orElseThrow());
    }

    @Test
    @DisplayName("lease가 만료된 소유자는 아무도 재선점하지 않았어도 갱신할 수 없다(DB 시계 판정)")
    void expiredOwnerCannotWrite() {
        insertQueued("Q1");
        long v = simulations.claim(1, LEASE).get(0).version();
        expireLease("Q1");
        assertTrue(simulations.renewLease("Q1", v, LEASE).isEmpty());
        assertTrue(simulations.updateOwnedState("Q1", v, running(SimulationStep.DISPATCH, 5, DispatchState.PENDING, null)).isEmpty());
        assertEquals(v, simulations.findById("Q1").orElseThrow().version());
    }

    @Test
    @DisplayName("lease 연장: 소유자만, DB now() 기준 새 만료 시각, version +1")
    void renewLease() {
        insertQueued("Q1");
        long v = simulations.claim(1, Duration.ofSeconds(5)).get(0).version();
        SimulationRow renewed = simulations.renewLease("Q1", v, Duration.ofMinutes(2)).orElseThrow();
        assertEquals(v + 1, renewed.version());
        assertEquals(0, renewed.attempts(), "renew is not a retry");
        Boolean extended = db.jdbc.getJdbcTemplate().queryForObject(
                "SELECT lease_until - now() > interval '119 seconds' FROM simulation", Boolean.class);
        assertTrue(Boolean.TRUE.equals(extended));
        assertTrue(simulations.renewLease("Q1", v, LEASE).isEmpty(), "old version after renew");
    }

    @Test
    @DisplayName("종료 상태 4개는 next_attempt_at·lease와 무관하게 claim되지 않고, 소유자 갱신으로도 되돌릴 수 없다")
    void terminalNeverReclaimedOrReversed() {
        insertRunnable("C", SimulationStatus.COMPLETED, 100, null, null, null, DispatchState.DONE, "JOB_C");
        insertRunnable("F", SimulationStatus.FALLBACK, 100, null, null, null, DispatchState.DONE, "JOB_F");
        insertRunnable("U", SimulationStatus.UNSUPPORTED, 20, null, null, "{\"code\":\"UNSUPPORTED\"}", DispatchState.DONE, null);
        insertRunnable("X", SimulationStatus.FAILED, 55, null, SimulationStep.PREDICT, "{\"code\":\"AI_TIMEOUT\"}",
                DispatchState.DONE, "JOB_X");
        assertTrue(simulations.claim(10, LEASE).isEmpty());

        // 상태 조건만 시험하려고 version·lease는 소유자 조건을 만족시킨다.
        db.jdbc.getJdbcTemplate().update("UPDATE simulation SET lease_until = now() + interval '1 minute'");
        for (String id : List.of("C", "F", "U", "X")) {
            SimulationRow before = simulations.findById(id).orElseThrow();
            assertTrue(simulations.updateOwnedState(id, before.version(),
                    running(SimulationStep.PREDICT, 50, DispatchState.POLLING, "JOB_NEW")).isEmpty(), id);
            assertTrue(simulations.renewLease(id, before.version(), LEASE).isEmpty(), id);
            assertEquals(before, simulations.findById(id).orElseThrow(), id + " unchanged");
        }
    }

    @Test
    @DisplayName("종료 전환: lease 해제·DONE·version +1, 이후 claim·갱신 불가")
    void terminalTransitionReleasesLease() {
        insertQueued("Q1");
        long v = simulations.claim(1, LEASE).get(0).version();
        SimulationRow failedRow = simulations.updateOwnedState("Q1", v, failed(SimulationStep.DISPATCH, 0)).orElseThrow();
        assertEquals(SimulationStatus.FAILED, failedRow.status());
        assertEquals(DispatchState.DONE, failedRow.dispatchState());
        assertEquals(SimulationStep.DISPATCH, failedRow.failedStep());
        assertNull(failedRow.leaseUntil());
        assertEquals(v + 1, failedRow.version());

        assertTrue(simulations.claim(10, LEASE).isEmpty());
        assertTrue(simulations.updateOwnedState("Q1", failedRow.version(),
                running(SimulationStep.PREDICT, 10, DispatchState.PENDING, null)).isEmpty());
    }

    @Test
    @DisplayName("POLLING claim·갱신은 기존 ai_job_id를 보존한다(다른 값·null로 덮어쓰지 않음)")
    void pollingKeepsAiJobId() {
        insertPolling("P1", "JOB_ORIGINAL");
        SimulationRow c = simulations.claim(1, LEASE).get(0);
        assertEquals("JOB_ORIGINAL", c.aiJobId());
        assertEquals(DispatchState.POLLING, c.dispatchState());

        SimulationRow u1 = simulations.updateOwnedState("P1", c.version(),
                running(SimulationStep.PREDICT, 60, DispatchState.POLLING, "JOB_OTHER")).orElseThrow();
        assertEquals("JOB_ORIGINAL", u1.aiJobId());
        SimulationRow u2 = simulations.updateOwnedState("P1", u1.version(),
                running(SimulationStep.SAVE_RESULT, 99, DispatchState.POLLING, null)).orElseThrow();
        assertEquals("JOB_ORIGINAL", u2.aiJobId());
    }

    @Test
    @DisplayName("PENDING → POLLING: I03이 준 ai_job_id를 비어 있을 때 저장")
    void pendingToPollingStoresAiJobId() {
        insertQueued("Q1");
        long v = simulations.claim(1, LEASE).get(0).version();
        SimulationRow u = simulations.updateOwnedState("Q1", v,
                running(SimulationStep.PREDICT, 20, DispatchState.POLLING, "JOB_NEW")).orElseThrow();
        assertEquals("JOB_NEW", u.aiJobId());
        assertEquals(DispatchState.POLLING, u.dispatchState());
        assertNotNull(u.leaseUntil(), "non-terminal keeps lease");
    }

    @Test
    @DisplayName("트랜잭션 롤백: claim 후 실패하면 lease·version이 원래대로, 다시 claim 가능")
    void claimRolledBackWithTransaction() {
        insertQueued("Q1");
        assertThrows(IllegalStateException.class, () -> db.tx.executeWithoutResult(status -> {
            assertEquals(1, simulations.claim(1, LEASE).size());
            throw new IllegalStateException("worker crashed before commit");
        }));
        SimulationRow after = simulations.findById("Q1").orElseThrow();
        assertEquals(0, after.attempts());
        assertEquals(0L, after.version());
        assertNull(after.leaseUntil());
        SimulationRow reclaimed = simulations.claim(1, LEASE).get(0);
        assertEquals(1L, reclaimed.version(), "rolled-back claim left no trace");
        assertEquals(0, reclaimed.attempts());
    }

    @Test
    @DisplayName("CHECK 위반 갱신은 예외, 같은 트랜잭션의 claim도 롤백")
    void invalidOwnedUpdateRejected() {
        insertQueued("Q1");
        SimulationStateChange inconsistent = new SimulationStateChange(
                new SimulationState(SimulationStatus.FAILED, 10, null, "AI_TIMEOUT", SimulationStep.DISPATCH),
                "{\"code\":\"AI_TIMEOUT\"}", DispatchState.PENDING, null, Instant.now());   // FAILED인데 DONE 아님
        DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class,
                () -> db.tx.executeWithoutResult(status -> {
                    long v = simulations.claim(1, LEASE).get(0).version();
                    simulations.updateOwnedState("Q1", v, inconsistent);
                }));
        assertConstraint(e, "ck_simulation_dispatch_done");
        SimulationRow after = simulations.findById("Q1").orElseThrow();
        assertEquals(SimulationStatus.QUEUED, after.status());
        assertEquals(0L, after.version());
    }

    @Test
    @DisplayName("next_attempt_at: 미래면 제외, 도래하면 대상, 오래된 순으로 limit만큼")
    void nextAttemptAtRespected() {
        insertQueued("A");
        insertQueued("B");
        insertQueued("C");
        setNextAttemptAt("A", "10 minutes");          // 아직 아님
        setNextAttemptAt("B", "-1 minute");
        setNextAttemptAt("C", "-2 minutes");          // 가장 오래됨

        List<SimulationRow> first = simulations.claim(1, LEASE);
        assertEquals(List.of("C"), first.stream().map(SimulationRow::simulationId).toList());
        assertEquals(List.of("B"), simulations.claim(10, LEASE).stream().map(SimulationRow::simulationId).toList());
        assertTrue(simulations.claim(10, LEASE).isEmpty());

        setNextAttemptAt("A", "-1 second");
        assertEquals(List.of("A"), simulations.claim(10, LEASE).stream().map(SimulationRow::simulationId).toList());
    }

    @Test
    @DisplayName("잘못된 인자: limit ≤ 0, lease ≤ 0")
    void invalidArguments() {
        assertThrows(IllegalArgumentException.class, () -> simulations.claim(0, LEASE));
        assertThrows(IllegalArgumentException.class, () -> simulations.claim(1, Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> simulations.renewLease("Q1", 0, Duration.ofSeconds(-1)));
    }
}
