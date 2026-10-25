package com.whatif.simulation.worker;

import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.persistence.QueueUpdateResult;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationResultRepository;
import com.whatif.simulation.persistence.SimulationResultRow;
import com.whatif.simulation.persistence.SimulationRow;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;

/**
 * 결과 INSERT와 COMPLETED/FALLBACK 전환을 한 DB 트랜잭션으로 커밋한다(CONTRACT 5장 결과 저장 항목).
 *
 * <p>프록시(@Transactional) 대신 {@link TransactionTemplate}으로 경계를 명시한다. 트랜잭션 안에서는 DB 작업만 한다
 * (I05 호출·검증·조합은 이미 끝난 뒤). 완료 전환이 APPLIED가 아니면 rollback-only로 표시해 결과 INSERT도 취소한다.
 * 커밋 전에는 다른 세션에 결과 행도 완료 상태도 보이지 않는다(READ COMMITTED).
 *
 * <p>예외는 그대로 던진다: 결과 PK 중복은 DuplicateKeyException, 그 외 DB 오류는 DataAccessException
 * (둘 다 트랜잭션은 이미 롤백됨). 호출자가 원인을 나눠 처리한다.
 */
final class ResultSaver {

    private final SimulationRepository simulations;
    private final SimulationResultRepository results;
    private final TransactionTemplate tx;

    ResultSaver(SimulationRepository simulations, SimulationResultRepository results, TransactionTemplate tx) {
        this.simulations = simulations;
        this.results = results;
        this.tx = tx;
    }

    /** @return APPLIED(커밋됨), NOT_OWNED 또는 DEADLINE_REACHED(둘 다 롤백됨) */
    QueueUpdateResult save(SimulationRow owned, SimulationStatus resultStatus, String publicResultJson,
                           String aiResultJson, Instant savedAt) {
        QueueUpdateResult r = tx.execute(status -> {
            results.insert(new SimulationResultRow(owned.simulationId(), publicResultJson, aiResultJson, savedAt));
            QueueUpdateResult completed = simulations.completeOwned(owned.simulationId(), owned.version(), resultStatus,
                    savedAt);
            if (!completed.applied()) {
                status.setRollbackOnly();
            }
            return completed;
        });
        if (r == null) {
            throw new IllegalStateException("transaction callback returned null");
        }
        return r;
    }
}
