package com.whatif.simulation.persistence;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * simulation 저장·조회와 DB worker 큐(claim·lease·소유자 갱신). 트랜잭션은 호출자가 연다.
 *
 * <p>큐 규칙(CONTRACT 45행, C4):
 * <ul>
 *   <li>실행 가능 = status QUEUED/RUNNING, next_attempt_at ≤ DB now(), lease 없음 또는 만료(lease_until &lt; DB now()).</li>
 *   <li>소유권은 dispatch_state가 아니라 lease_until과 version이다. claim은 dispatch_state·ai_job_id를 바꾸지 않는다.</li>
 *   <li>소유자 갱신은 claim이 돌려준 version이 그대로이고, 비종료 상태이며, lease가 DB 시계로 아직 유효할 때만 1건 갱신된다.
 *       0건(Optional.empty)은 경쟁에서 졌거나 소유권을 잃은 것이다. 갱신마다 version이 1 오른다.</li>
 *   <li>lease 판정은 모두 DB 시계(now())를 쓴다. updated_at 등 Public 시각은 애플리케이션 시계 값을 받는다.</li>
 *   <li>version은 claim·lease 연장·소유자 상태 변경마다 1 오르는 소유권·낙관적 잠금 값이다.
 *       attempts는 실패 후 재시도 예약 횟수이며 재시도 예약에서만 올린다. claim·lease 재선점·I04 폴링으로는 오르지 않는다.</li>
 * </ul>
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

    /**
     * 실행 가능한 작업을 next_attempt_at 순으로 최대 limit건 claim한다(FOR UPDATE SKIP LOCKED, 한 문장).
     * claim한 행은 lease_until = DB now() + lease, version + 1. attempts는 바꾸지 않는다. 다른 세션이 잠근 행은 기다리지 않고 건너뛴다.
     * 짧은 트랜잭션(auto-commit 또는 claim만 하는 트랜잭션)에서 호출한다. 바깥 트랜잭션이 롤백되면 claim도 취소된다.
     *
     * @return claim한 행(갱신 후 값). 반환된 version이 이후 소유자 갱신의 기대 version이다. 대상이 없으면 빈 목록
     */
    List<SimulationRow> claim(int limit, Duration lease);

    /** 소유자가 lease를 DB now() + lease로 연장한다. version + 1. 소유권이 없으면 empty. */
    Optional<SimulationRow> renewLease(String simulationId, long expectedVersion, Duration lease);

    /**
     * 소유자가 Public 상태를 바꾼다. version + 1. 종료 상태로 바뀌면 lease_until = NULL.
     * ai_job_id는 비어 있을 때만 채운다(POLLING 이후 기존 Job 보존). 소유권이 없거나 이미 종료 상태면 empty.
     * CHECK 위반은 DataIntegrityViolationException.
     */
    Optional<SimulationRow> updateOwnedState(String simulationId, long expectedVersion, SimulationStateChange change);
}
