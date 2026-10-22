package com.whatif.simulation.persistence.jdbc;

import com.whatif.simulation.domain.simulation.RetryBackoff;
import com.whatif.simulation.persistence.QueueUpdateResult;
import com.whatif.simulation.persistence.QueueUpdateResult.Outcome;
import com.whatif.simulation.persistence.SimulationRow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 재시도·폴링 예약과 claim의 다중 세션 경쟁. 세션마다 별도 물리 연결을 쓴다. */
class JdbcWorkerSchedulingConcurrencyIT extends JdbcQueueTestSupport {

    private static final RetryBackoff BACKOFF = RetryBackoff.contractDefault();
    private final ExecutorService pool = Executors.newFixedThreadPool(8);

    @AfterEach
    void shutdownPool() throws InterruptedException {
        pool.shutdownNow();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
    }

    @Test
    @DisplayName("claim+재시도 예약이 커밋 전이면 다른 worker는 건너뛰고, 커밋 후엔 예정 시각 전이라 claim 불가, 도래 후 claim")
    void retryInFlightVersusClaim() throws Exception {
        insertQueued("R1");
        try (Session owner = openSession(false); Session other = openSession(true)) {
            SimulationRow owned = owner.simulations.claim(1, LEASE).get(0);
            assertTrue(owner.simulations.scheduleRetry(owned, BACKOFF).applied());
            assertTrue(other.simulations.claim(10, LEASE).isEmpty(), "locked by the owner -> skipped");
            owner.commit();
            assertTrue(other.simulations.claim(10, LEASE).isEmpty(), "next_attempt_at is ~2s ahead");

            setNextAttemptAt("R1", "-1 second");
            SimulationRow next = other.simulations.claim(10, LEASE).get(0);
            assertEquals(2L + 1, next.version());   // claim(1) → retry(2) → claim(3)
            assertEquals(1, next.attempts());
        }
    }

    @Test
    @DisplayName("lease가 만료된 worker의 재시도 예약 vs 새 worker의 claim: 커밋 전에도(대기 없이) 후에도 NOT_OWNED, attempts 그대로")
    void expiredOwnerRetryVersusReclaim() throws Exception {
        insertQueued("R1");
        SimulationRow stale = simulations.claim(1, LEASE).get(0);
        expireLease("R1");

        try (Session b = openSession(false); Session lateA = openSession(true)) {
            SimulationRow byB = b.simulations.claim(1, LEASE).get(0);
            long started = System.nanoTime();
            assertEquals(Outcome.NOT_OWNED, lateA.simulations.scheduleRetry(stale, BACKOFF).outcome());
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 5_000, "must not wait for B");
            b.commit();
            assertEquals(Outcome.NOT_OWNED, lateA.simulations.scheduleRetry(stale, BACKOFF).outcome());

            SimulationRow finalRow = simulations.findById("R1").orElseThrow();
            assertEquals(byB.version(), finalRow.version());
            assertEquals(0, finalRow.attempts());
            assertEquals(byB.leaseUntil(), finalRow.leaseUntil());
        }
    }

    @Test
    @DisplayName("같은 version으로 폴링 예약(X)과 재시도 예약(Y)이 경쟁: Y는 잠금을 기다리고 X 커밋 → Y NOT_OWNED / X 롤백 → Y APPLIED")
    void pollVersusRetrySameVersion() throws Exception {
        for (boolean pollCommits : new boolean[]{true, false}) {
            String id = pollCommits ? "PC" : "PR";
            insertPolling(id, "JOB_" + id);
            SimulationRow owned = simulations.claim(10, LEASE).stream()
                    .filter(r -> r.simulationId().equals(id)).findFirst().orElseThrow();

            try (Session x = openSession(false); Session y = openSession(true)) {
                assertTrue(x.simulations.schedulePoll(id, owned.version(), Duration.ofSeconds(2)).applied());
                Future<QueueUpdateResult> retry = pool.submit(() -> y.simulations.scheduleRetry(owned, BACKOFF));
                awaitLockWaiter();
                assertFalse(retry.isDone(), "Y must wait for X's row lock");
                if (pollCommits) {
                    x.commit();
                } else {
                    x.rollback();
                }
                assertEquals(pollCommits ? Outcome.NOT_OWNED : Outcome.APPLIED, retry.get(30, TimeUnit.SECONDS).outcome());
            }
            SimulationRow finalRow = simulations.findById(id).orElseThrow();
            assertEquals(owned.version() + 1, finalRow.version(), "exactly one of the two applied");
            assertEquals(pollCommits ? 0 : 1, finalRow.attempts(), "poll keeps attempts, retry adds one");
            assertEquals("JOB_" + id, finalRow.aiJobId());
        }
    }

    @Test
    @DisplayName("재시도 예정 시각이 지난 작업 20건을 worker 8개가 동시에 claim: 각 작업 정확히 한 번, attempts 1 유지")
    void dueRetriesClaimedOnceByConcurrentWorkers() throws Exception {
        for (int i = 0; i < 20; i++) {
            insertQueued(String.format("D%02d", i));
        }
        for (SimulationRow owned : simulations.claim(20, LEASE)) {
            assertTrue(simulations.scheduleRetry(owned, BACKOFF).applied());
        }
        db.jdbc.getJdbcTemplate().update("UPDATE simulation SET next_attempt_at = now() - interval '1 second'");

        CountDownLatch start = new CountDownLatch(1);
        List<Future<List<String>>> workers = new ArrayList<>();
        for (int w = 0; w < 8; w++) {
            workers.add(pool.submit(() -> {
                List<String> mine = new ArrayList<>();
                try (Session s = openSession(true)) {
                    start.await();
                    List<SimulationRow> batch;
                    while (!(batch = s.simulations.claim(2, LEASE)).isEmpty()) {
                        batch.forEach(r -> mine.add(r.simulationId()));
                    }
                }
                return mine;
            }));
        }
        start.countDown();
        List<String> all = new ArrayList<>();
        for (Future<List<String>> f : workers) {
            all.addAll(f.get(60, TimeUnit.SECONDS));
        }
        assertEquals(20, all.size(), "claims: " + all);
        assertEquals(20, new HashSet<>(all).size(), "duplicate claim: " + all);
        assertEquals(20, db.jdbc.getJdbcTemplate().queryForObject(
                "SELECT count(*) FROM simulation WHERE attempts = 1 AND version = 3 AND lease_until > now()", Integer.class));
    }
}
