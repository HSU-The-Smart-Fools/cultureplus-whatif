package com.whatif.app.web;

import com.whatif.simulation.domain.simulation.RetryBackoff;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.QueueUpdateResult;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationRow;
import com.whatif.simulation.persistence.SimulationStateChange;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** 테스트 전용: 실제 JDBC Repository에 위임하되, failNextInsert면 Simulation INSERT를 DB 오류로 실패시킨다(원자성 시험). */
final class FailingSimulationRepository implements SimulationRepository {

    private final SimulationRepository delegate;
    volatile boolean failNextInsert;

    FailingSimulationRepository(SimulationRepository delegate) {
        this.delegate = delegate;
    }

    @Override
    public void insert(SimulationRow row) {
        if (failNextInsert) {
            failNextInsert = false;
            throw new DataAccessResourceFailureException("simulated connection loss during simulation insert");
        }
        delegate.insert(row);
    }

    @Override public Optional<SimulationRow> findById(String id) { return delegate.findById(id); }
    @Override public Optional<SimulationRow> findByPlanId(String planId) { return delegate.findByPlanId(planId); }
    @Override public Optional<SimulationRow> findByIdempotencyKey(String key) { return delegate.findByIdempotencyKey(key); }
    @Override public List<SimulationRow> claim(int limit, Duration lease) { return delegate.claim(limit, lease); }
    @Override public Optional<SimulationRow> renewLease(String id, long v, Duration lease) { return delegate.renewLease(id, v, lease); }
    @Override public Optional<SimulationRow> updateOwnedState(String id, long v, SimulationStateChange c) {
        return delegate.updateOwnedState(id, v, c);
    }
    @Override public QueueUpdateResult scheduleRetry(SimulationRow owned, RetryBackoff backoff) {
        return delegate.scheduleRetry(owned, backoff);
    }
    @Override public QueueUpdateResult schedulePoll(String id, long v, Duration delay) { return delegate.schedulePoll(id, v, delay); }
    @Override public QueueUpdateResult failOnDeadline(String id, long v, SimulationStep step, String message, Instant at) {
        return delegate.failOnDeadline(id, v, step, message, at);
    }
    @Override public QueueUpdateResult completeOwned(String id, long v, SimulationStatus status, Instant at) {
        return delegate.completeOwned(id, v, status, at);
    }
    @Override public QueueUpdateResult finishUnsupported(String id, long v, SimulationStep step, String errorJson, Instant at) {
        return delegate.finishUnsupported(id, v, step, errorJson, at);
    }
    @Override public QueueUpdateResult failBeforeDeadline(String id, long v, SimulationStep step, String errorJson, Instant at) {
        return delegate.failBeforeDeadline(id, v, step, errorJson, at);
    }
}
