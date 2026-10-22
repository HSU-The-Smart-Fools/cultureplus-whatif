package com.whatif.simulation.persistence;

import java.util.Optional;

/**
 * simulation 저장·조회. 트랜잭션은 호출자가 연다.
 *
 * <p>상태 갱신(claim·lease·진행·종료)은 Worker 단계에서 version 조건부 UPDATE로 추가한다.
 */
public interface SimulationRepository {

    /**
     * 새 행 INSERT. simulation_id·plan_id·idempotency_key·ai_job_id 중복은 DuplicateKeyException,
     * CHECK·FK 위반은 DataIntegrityViolationException.
     */
    void insert(SimulationRow row);

    Optional<SimulationRow> findById(String simulationId);

    Optional<SimulationRow> findByPlanId(String planId);

    /** P06 재요청 판정용. */
    Optional<SimulationRow> findByIdempotencyKey(String idempotencyKey);
}
