package com.whatif.simulation.persistence.jdbc;

import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.SimulationRow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 실제 PostgreSQL 세션 여러 개(물리 연결마다 한 세션)로 claim·소유자 갱신 경쟁을 시험한다.
 * 동기화는 수면 시간이 아니라 트랜잭션 보유와 pg_stat_activity의 잠금 대기 확인으로 한다.
 */
class JdbcSimulationQueueConcurrencyIT extends JdbcQueueTestSupport {

    private final ExecutorService pool = Executors.newFixedThreadPool(8);

    @AfterEach
    void shutdownPool() throws InterruptedException {
        pool.shutdownNow();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
    }

    @Test
    @DisplayName("worker 8개가 동시에 40건을 claim: 모든 작업이 정확히 한 번씩, version 1, attempts 0")
    void concurrentWorkersClaimEachJobOnce() throws Exception {
        for (int i = 0; i < 40; i++) {
            insertQueued(String.format("J%02d", i));
        }
        CountDownLatch start = new CountDownLatch(1);
        List<Future<List<String>>> workers = new ArrayList<>();
        for (int w = 0; w < 8; w++) {
            workers.add(pool.submit(() -> {
                List<String> mine = new ArrayList<>();
                try (Session s = openSession(true)) {
                    start.await();
                    while (true) {
                        List<SimulationRow> batch = s.simulations.claim(3, LEASE);
                        if (batch.isEmpty()) {
                            return mine;
                        }
                        batch.forEach(r -> mine.add(r.simulationId()));
                    }
                }
            }));
        }
        start.countDown();

        List<String> all = new ArrayList<>();
        for (Future<List<String>> f : workers) {
            all.addAll(f.get(60, TimeUnit.SECONDS));
        }
        assertEquals(40, all.size(), "claims: " + all);
        assertEquals(40, new HashSet<>(all).size(), "duplicate claim: " + all);
        assertEquals(40, db.jdbc.getJdbcTemplate().queryForObject(
                "SELECT count(*) FROM simulation WHERE attempts = 0 AND version = 1 AND lease_until > now()", Integer.class));
    }

    @Test
    @DisplayName("SKIP LOCKED: 다른 세션이 claim 트랜잭션을 열고 있는 행은 기다리지 않고 건너뛰고, 커밋 후에도 lease로 제외")
    void skipLockedRowsWithoutWaiting() throws Exception {
        insertQueued("R1");
        insertQueued("R2");
        insertQueued("R3");
        setNextAttemptAt("R1", "-1 hour");   // A가 먼저 잡도록 가장 오래된 행

        try (Session a = openSession(false); Session b = openSession(true)) {
            assertEquals("R1", a.simulations.claim(1, LEASE).get(0).simulationId());   // 커밋 전, 행 잠금 보유

            long started = System.nanoTime();
            Set<String> byB = ids(b.simulations.claim(10, LEASE));
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            assertEquals(Set.of("R2", "R3"), byB);
            assertTrue(elapsedMs < 5_000, "B must not wait for A's lock: " + elapsedMs + "ms");

            a.commit();
            assertTrue(b.simulations.claim(10, LEASE).isEmpty(), "R1 lease is now valid");
        }
        assertEquals(1L, simulations.findById("R1").orElseThrow().version(), "claimed exactly once (by A)");
    }

    @Test
    @DisplayName("claim 트랜잭션 롤백: 잡고 있던 행은 다른 worker가 바로 claim, version 1(롤백분 미반영), attempts 0")
    void rolledBackClaimIsReclaimedByOtherWorker() throws Exception {
        insertQueued("R1");
        try (Session a = openSession(false); Session b = openSession(true)) {
            assertEquals(1, a.simulations.claim(1, LEASE).size());
            assertTrue(b.simulations.claim(1, LEASE).isEmpty(), "locked by A");
            a.rollback();
            SimulationRow byB = b.simulations.claim(1, LEASE).get(0);
            assertEquals("R1", byB.simulationId());
            assertEquals(0, byB.attempts());
            assertEquals(1L, byB.version());
        }
    }

    @Test
    @DisplayName("늦은 worker: 새 소유자의 claim이 커밋 전이면 만료 lease로 즉시 0건(대기 없음), 커밋 후엔 version 불일치로 0건")
    void lateWorkerLosesBeforeAndAfterReclaimCommit() throws Exception {
        insertQueued("R1");
        long oldVersion = simulations.claim(1, LEASE).get(0).version();   // worker A, v1
        expireLease("R1");

        try (Session b = openSession(false); Session lateA = openSession(true)) {
            long newVersion = b.simulations.claim(1, LEASE).get(0).version();   // worker B, v2, 커밋 전
            assertEquals(oldVersion + 1, newVersion);

            long started = System.nanoTime();
            assertTrue(lateA.simulations.updateOwnedState("R1", oldVersion, failed(SimulationStep.DISPATCH, 0)).isEmpty(),
                    "expired lease in the committed row -> 0 rows");
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 5_000, "must not wait for B");
            b.commit();

            assertTrue(lateA.simulations.updateOwnedState("R1", oldVersion, failed(SimulationStep.DISPATCH, 0)).isEmpty(),
                    "B's lease is valid but version moved on -> 0 rows");
            assertTrue(lateA.simulations.renewLease("R1", oldVersion, LEASE).isEmpty());
        }
        SimulationRow finalRow = simulations.findById("R1").orElseThrow();
        assertEquals(2L, finalRow.version());
        assertEquals(0, finalRow.attempts(), "lease expiry + reclaim is not a retry");
        assertEquals(SimulationStatus.QUEUED, finalRow.status(), "B's claim kept, A's FAILED not applied");
    }

    @Test
    @DisplayName("같은 version으로 두 세션이 동시에 갱신: 먼저 잡은 쪽 커밋 → 다른 쪽 0건 / 롤백 → 다른 쪽 1건")
    void sameVersionUpdateRace() throws Exception {
        for (boolean firstCommits : new boolean[]{true, false}) {
            String id = firstCommits ? "RC" : "RR";
            insertQueued(id);
            long v = simulations.claim(10, LEASE).get(0).version();

            try (Session x = openSession(false); Session y = openSession(true)) {
                assertTrue(x.simulations.updateOwnedState(id, v,
                        running(SimulationStep.PREDICT, 30, DispatchState.POLLING, "JOB_X_" + id)).isPresent());
                Future<Optional<SimulationRow>> yResult = pool.submit(() -> y.simulations.updateOwnedState(id, v,
                        running(SimulationStep.PREDICT, 35, DispatchState.POLLING, "JOB_Y_" + id)));
                awaitLockWaiter();
                assertFalse(yResult.isDone(), "Y must wait for X's row lock");
                if (firstCommits) {
                    x.commit();
                } else {
                    x.rollback();
                }
                Optional<SimulationRow> y1 = yResult.get(30, TimeUnit.SECONDS);
                assertEquals(!firstCommits, y1.isPresent(), "firstCommits=" + firstCommits);
            }
            SimulationRow finalRow = simulations.findById(id).orElseThrow();
            assertEquals(v + 1, finalRow.version());
            assertEquals(firstCommits ? "JOB_X_" + id : "JOB_Y_" + id, finalRow.aiJobId());
        }
    }

    @Test
    @DisplayName("종료 전환 경쟁: 소유자가 FAILED로 끝내는 중이면 다른 worker의 claim은 건너뛰고, 커밋 후에도 claim 불가")
    void terminalCommitRacesWithClaim() throws Exception {
        insertQueued("R1");
        try (Session owner = openSession(false); Session other = openSession(true)) {
            // 소유자 트랜잭션: claim과 FAILED 전환을 하고 아직 커밋하지 않는다. 다른 세션에는 커밋된 QUEUED(claim 대상)로 보인다.
            long v = owner.simulations.claim(1, LEASE).get(0).version();
            assertTrue(owner.simulations.updateOwnedState("R1", v, failed(SimulationStep.DISPATCH, 0)).isPresent());
            assertTrue(other.simulations.claim(10, LEASE).isEmpty(), "row locked by the owner -> skipped");
            owner.commit();
            assertTrue(other.simulations.claim(10, LEASE).isEmpty(), "terminal after commit");
        }
        SimulationRow finalRow = simulations.findById("R1").orElseThrow();
        assertEquals(SimulationStatus.FAILED, finalRow.status());
        assertEquals(2L, finalRow.version());
        assertEquals(0, finalRow.attempts());
    }

    private static Set<String> ids(List<SimulationRow> rows) {
        Set<String> ids = new HashSet<>();
        rows.forEach(r -> ids.add(r.simulationId()));
        return ids;
    }
}
