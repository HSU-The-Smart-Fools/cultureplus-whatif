package com.whatif.simulation.persistence;

import java.util.Optional;

/**
 * simulation_result 저장·조회. 트랜잭션은 호출자가 연다.
 *
 * <p>결과 INSERT와 simulation의 COMPLETED/FALLBACK·DONE 전환은 서비스 계층이 한 트랜잭션으로 묶는다.
 */
public interface SimulationResultRepository {

    /** 새 행 INSERT. 같은 simulation_id 두 번째 저장은 DuplicateKeyException, 없는 Simulation은 DataIntegrityViolationException. */
    void insert(SimulationResultRow row);

    Optional<SimulationResultRow> findBySimulationId(String simulationId);
}
