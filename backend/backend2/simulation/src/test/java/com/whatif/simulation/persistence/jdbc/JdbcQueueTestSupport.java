package com.whatif.simulation.persistence.jdbc;

import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.SimulationState;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.SimulationRow;
import com.whatif.simulation.persistence.SimulationStateChange;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Worker 큐 테스트 공통. lease·next_attempt_at은 DB 시계(now())로 판정하므로 행 시각을 실제 현재 시각 기준으로 만든다
 * (호스트와 컨테이너 시계 차이를 흡수하도록 5분 여유).
 */
abstract class JdbcQueueTestSupport extends JdbcRepositoryTestBase {

    static final Duration LEASE = Duration.ofSeconds(30);

    /** 지금 바로 claim 대상인 행. status·dispatch·ai_job_id를 지정한다(Public 상태 조합은 CHECK에 맞게 호출자가 고른다). */
    SimulationRow insertRunnable(String id, SimulationStatus status, int progress, SimulationStep currentStep,
                                 SimulationStep failedStep, String errorJson, DispatchState dispatchState, String aiJobId) {
        Instant past = Instant.now().minus(5, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MICROS);
        plans.insert(sealedPlanWithoutDraft("PLN_" + id));
        SimulationRow q = queuedSimulation(id, "PLN_" + id, "IDEM_KEY_" + id);   // 형식 8자 이상
        SimulationRow row = new SimulationRow(q.simulationId(), q.planId(), q.idempotencyKey(), q.publicRequestHash(),
                q.requestId(), q.normalizedRequestJson(), q.facilitySnapshotJson(), q.acceptedResponseJson(),
                q.aiRequestJson(), q.fallbackModelVersionsJson(), aiJobId, q.dataMode(), q.forecastOrigin(),
                q.dataSnapshotId(), q.modelVersion(), status, progress, currentStep, failedStep, errorJson,
                past, past, past.plus(1, ChronoUnit.HOURS), dispatchState, 0, past, null, 0L);
        simulations.insert(row);
        return row;
    }

    SimulationRow insertQueued(String id) {
        return insertRunnable(id, SimulationStatus.QUEUED, 0, null, null, null, DispatchState.PENDING, null);
    }

    SimulationRow insertPolling(String id, String aiJobId) {
        return insertRunnable(id, SimulationStatus.RUNNING, 40, SimulationStep.PREDICT, null, null, DispatchState.POLLING, aiJobId);
    }

    /** 시간 경과 대신 lease를 DB 시계 기준 과거로 옮긴다(version은 그대로). */
    void expireLease(String id) {
        db.jdbc.getJdbcTemplate().update("UPDATE simulation SET lease_until = now() - interval '1 second' WHERE simulation_id = ?", id);
    }

    /** 이전 재시도 예약 횟수를 흉내 낸다(재시도 예약 기능은 다음 단계). 0이 아닌 값이 보존되는지 보려고 쓴다. */
    void setAttempts(String id, int attempts) {
        db.jdbc.getJdbcTemplate().update("UPDATE simulation SET attempts = ? WHERE simulation_id = ?", attempts, id);
    }

    /** deadline_at을 DB 시계 기준으로 옮긴다(예: "-1 second"면 이미 지남). */
    void setDeadline(String id, String intervalFromNow) {
        db.jdbc.getJdbcTemplate().update(
                "UPDATE simulation SET deadline_at = now() + CAST(? AS interval) WHERE simulation_id = ?", intervalFromNow, id);
    }

    /** next_attempt_at까지 남은 시간(초, DB 시계). */
    double secondsUntilNextAttempt(String id) {
        Double s = db.jdbc.getJdbcTemplate().queryForObject(
                "SELECT EXTRACT(EPOCH FROM next_attempt_at - now())::float8 FROM simulation WHERE simulation_id = ?",
                Double.class, id);
        return s == null ? Double.NaN : s;
    }

    void setNextAttemptAt(String id, String intervalFromNow) {
        db.jdbc.getJdbcTemplate().update(
                "UPDATE simulation SET next_attempt_at = now() + CAST(? AS interval) WHERE simulation_id = ?", intervalFromNow, id);
    }

    static SimulationStateChange running(SimulationStep step, int progress, DispatchState dispatchState, String aiJobId) {
        return new SimulationStateChange(new SimulationState(SimulationStatus.RUNNING, progress, step, null),
                null, dispatchState, aiJobId, Instant.now());
    }

    static SimulationStateChange failed(SimulationStep failedStep, int progress) {
        return new SimulationStateChange(
                new SimulationState(SimulationStatus.FAILED, progress, null, "AI_TIMEOUT", failedStep),
                "{\"code\":\"AI_TIMEOUT\"}", DispatchState.DONE, null, Instant.now());
    }

    /** 독립된 DB 세션(물리 연결 하나). autoCommit=false면 호출자가 commit/rollback한다. */
    Session openSession(boolean autoCommit) throws SQLException {
        Connection c = db.dataSource.getConnection();
        c.setAutoCommit(autoCommit);
        try (Statement st = c.createStatement()) {
            st.execute("SET lock_timeout = '30s'");
            st.execute("SET application_name = 'jdbc-it-session'");
        }
        if (!autoCommit) {
            c.commit();
        }
        return new Session(c);
    }

    /** 다른 세션 중 행 잠금을 기다리는 세션이 생길 때까지(최대 20초) 기다린다. */
    void awaitLockWaiter() throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (System.nanoTime() < deadline) {
            Integer waiting = db.jdbc.getJdbcTemplate().queryForObject("""
                    SELECT count(*) FROM pg_stat_activity
                     WHERE datname = current_database() AND application_name = 'jdbc-it-session'
                       AND wait_event_type = 'Lock'""", Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(20);
        }
        assertTrue(false, "no session started waiting for a row lock within 20s");
    }

    static final class Session implements AutoCloseable {
        final Connection connection;
        final JdbcSimulationRepository simulations;

        Session(Connection connection) {
            this.connection = connection;
            this.simulations = new JdbcSimulationRepository(
                    new NamedParameterJdbcTemplate(new SingleConnectionDataSource(connection, true)));
        }

        void commit() throws SQLException {
            connection.commit();
        }

        void rollback() throws SQLException {
            connection.rollback();
        }

        @Override
        public void close() throws SQLException {
            if (!connection.getAutoCommit()) {
                connection.rollback();
            }
            connection.close();
        }
    }
}
