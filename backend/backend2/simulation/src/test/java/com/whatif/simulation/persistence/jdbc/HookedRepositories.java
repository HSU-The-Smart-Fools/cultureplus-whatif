package com.whatif.simulation.persistence.jdbc;

import com.whatif.simulation.domain.simulation.RetryBackoff;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.QueueUpdateResult;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationResultRepository;
import com.whatif.simulation.persistence.SimulationResultRow;
import com.whatif.simulation.persistence.SimulationRow;
import com.whatif.simulation.persistence.SimulationStateChange;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/** 테스트 전용: 실제 JDBC Repository에 고장·멈춤 지점을 끼운다(결과 저장 트랜잭션 안의 동작을 관찰하려고). */
final class HookedRepositories {

    private HookedRepositories() {
    }

    /** 결과 INSERT 전후 훅. beforeInsert가 예외를 던지면 INSERT 실패를 흉내 낸다. */
    static final class Results implements SimulationResultRepository {
        private final SimulationResultRepository delegate;
        volatile Runnable beforeInsert = () -> { };
        volatile Runnable afterInsert = () -> { };

        Results(SimulationResultRepository delegate) {
            this.delegate = delegate;
        }

        @Override
        public void insert(SimulationResultRow row) {
            beforeInsert.run();
            delegate.insert(row);
            afterInsert.run();
        }

        @Override
        public Optional<SimulationResultRow> findBySimulationId(String simulationId) {
            return delegate.findBySimulationId(simulationId);
        }
    }

    /** 완료 전환(completeOwned) 직후 훅. 트랜잭션 커밋 전에 실행된다. 폴링·재시도 예약 호출 횟수도 센다. */
    static final class Simulations implements SimulationRepository {
        private final SimulationRepository delegate;
        volatile Runnable afterComplete = () -> { };
        final AtomicInteger schedulePolls = new AtomicInteger();
        final AtomicInteger scheduleRetries = new AtomicInteger();

        Simulations(SimulationRepository delegate) {
            this.delegate = delegate;
        }

        @Override
        public QueueUpdateResult completeOwned(String simulationId, long expectedVersion, SimulationStatus resultStatus,
                                               Instant updatedAt) {
            QueueUpdateResult r = delegate.completeOwned(simulationId, expectedVersion, resultStatus, updatedAt);
            afterComplete.run();
            return r;
        }

        @Override public void insert(SimulationRow row) { delegate.insert(row); }
        @Override public Optional<SimulationRow> findById(String id) { return delegate.findById(id); }
        @Override public Optional<SimulationRow> findByPlanId(String planId) { return delegate.findByPlanId(planId); }
        @Override public Optional<SimulationRow> findByIdempotencyKey(String key) { return delegate.findByIdempotencyKey(key); }
        @Override public List<SimulationRow> claim(int limit, Duration lease) { return delegate.claim(limit, lease); }
        @Override public Optional<SimulationRow> renewLease(String id, long v, Duration lease) { return delegate.renewLease(id, v, lease); }
        @Override public Optional<SimulationRow> updateOwnedState(String id, long v, SimulationStateChange c) {
            return delegate.updateOwnedState(id, v, c);
        }
        @Override public QueueUpdateResult scheduleRetry(SimulationRow owned, RetryBackoff backoff) {
            scheduleRetries.incrementAndGet();
            return delegate.scheduleRetry(owned, backoff);
        }
        @Override public QueueUpdateResult schedulePoll(String id, long v, Duration delay) {
            schedulePolls.incrementAndGet();
            return delegate.schedulePoll(id, v, delay);
        }
        @Override public QueueUpdateResult failOnDeadline(String id, long v, SimulationStep step, String message, Instant at) {
            return delegate.failOnDeadline(id, v, step, message, at);
        }
        @Override public QueueUpdateResult finishUnsupported(String id, long v, SimulationStep step, String errorJson, Instant at) {
            return delegate.finishUnsupported(id, v, step, errorJson, at);
        }
        @Override public QueueUpdateResult failBeforeDeadline(String id, long v, SimulationStep step, String errorJson, Instant at) {
            return delegate.failBeforeDeadline(id, v, step, errorJson, at);
        }
    }
}
