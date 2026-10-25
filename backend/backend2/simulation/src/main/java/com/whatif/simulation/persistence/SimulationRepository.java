package com.whatif.simulation.persistence;

import com.whatif.simulation.domain.simulation.RetryBackoff;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * simulation 저장·조회와 DB worker 큐(claim·lease·소유자 갱신). 트랜잭션은 호출자가 연다.
 *
 * <p>큐 규칙(CONTRACT 4장 DB worker 큐 항목, C4):
 * <ul>
 *   <li>실행 가능 = status QUEUED/RUNNING, next_attempt_at ≤ DB now(), lease 없음 또는 만료(lease_until &lt; DB now()).</li>
 *   <li>소유권은 dispatch_state가 아니라 lease_until과 version이다. claim은 dispatch_state·ai_job_id를 바꾸지 않는다.</li>
 *   <li>소유자 갱신은 claim이 돌려준 version이 그대로이고, 비종료 상태이며, lease가 DB 시계로 아직 유효할 때만 1건 갱신된다.
 *       0건(Optional.empty)은 경쟁에서 졌거나 소유권을 잃은 것이다. 갱신마다 version이 1 오른다.</li>
 *   <li>lease·deadline 판정은 모두 DB 시계(now())를 쓴다. updated_at 등 Public 시각은 애플리케이션 시계 값을 받되,
 *       소유자 갱신은 updated_at을 기존 값보다 뒤로 돌리지 않는다(GREATEST, 인스턴스 간 시계 차이 대비).</li>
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

    /**
     * 소유자가 lease를 DB now() + lease로 연장한다(I03 직전 확인). version + 1.
     * 소유권이 없거나 DB now() ≥ deadline_at이면 empty(deadline 뒤에는 I03를 보내지 않는다).
     */
    Optional<SimulationRow> renewLease(String simulationId, long expectedVersion, Duration lease);

    /**
     * 소유자가 Public 상태를 바꾼다. version + 1. 종료 상태로 바뀌면 lease_until = NULL.
     * ai_job_id는 비어 있을 때만 채운다(POLLING 이후 기존 Job 보존). 소유권이 없거나 이미 종료 상태면 empty.
     * CHECK 위반은 DataIntegrityViolationException.
     */
    Optional<SimulationRow> updateOwnedState(String simulationId, long expectedVersion, SimulationStateChange change);

    /**
     * 실패 후 재시도 예약(소유자만, DB now() &lt; deadline_at일 때만). 한 UPDATE에서
     * attempts + 1, next_attempt_at = LEAST(DB now() + backoff.delayAfter(owned.attempts()), deadline_at),
     * lease_until = NULL(반납), version + 1. Public 상태·progress·dispatch_state·ai_job_id·updated_at은 바꾸지 않는다.
     *
     * @param owned claim 또는 직전 소유자 갱신이 돌려준 행. version이 기대 version, attempts가 백오프 기준이다
     *              (version이 같으면 DB의 attempts도 같다)
     * @return APPLIED, NOT_OWNED, DEADLINE_REACHED(이미 deadline이 지나 예약 안 함)
     */
    QueueUpdateResult scheduleRetry(SimulationRow owned, RetryBackoff backoff);

    /**
     * 정상 AI 폴링 예약(소유자만, dispatch_state = POLLING, DB now() &lt; deadline_at일 때만). 한 UPDATE에서
     * next_attempt_at = LEAST(DB now() + delay, deadline_at), lease_until = NULL(반납), version + 1.
     * attempts·Public 상태·progress·dispatch_state·ai_job_id·updated_at은 바꾸지 않는다. 진행률을 바꾸려면 먼저 updateOwnedState.
     *
     * @return APPLIED, NOT_OWNED, DEADLINE_REACHED
     * @throws IllegalStateException 소유자인데 dispatch_state가 POLLING이 아님(호출 순서 오류)
     */
    QueueUpdateResult schedulePoll(String simulationId, long expectedVersion, Duration delay);

    /**
     * deadline 초과 종료(소유자만, DB now() ≥ deadline_at일 때만): FAILED, error_jsonb =
     * {code: AI_TIMEOUT, message, field: null, details: {}, request_id: 행의 request_id(C3)}, current_step = NULL,
     * failed_step = failedStep, dispatch_state = DONE, lease_until = NULL, version + 1, updated_at = updatedAt.
     * progress(마지막 0~99)와 ai_job_id는 보존한다. 종료 상태(COMPLETED 등)는 소유자 조건에서 제외되어 바뀌지 않는다.
     *
     * <p>소유자 없는 만료 작업은 먼저 claim(lease 만료 → SKIP LOCKED 선점)한 뒤 이 메서드로 끝낸다.
     *
     * @param failedStep 실제로 실패한 단계. 추측하지 않도록 호출자가 반드시 정한다
     * @param message    error.message (examples 21·23의 문구가 달라 호출자가 정한다)
     * @return APPLIED, NOT_OWNED, DEADLINE_NOT_REACHED
     */
    QueueUpdateResult failOnDeadline(String simulationId, long expectedVersion, SimulationStep failedStep, String message,
                                     Instant updatedAt);

    /**
     * 결과 저장과 같은 트랜잭션에서 완료 전환(소유자만, DB now() &lt; deadline_at일 때만, CONTRACT 5장 결과 저장 항목):
     * status = COMPLETED|FALLBACK, progress = 100, current_step·failed_step·error_jsonb = NULL, dispatch_state = DONE,
     * lease_until = NULL, version + 1, updated_at = updatedAt. ai_job_id는 보존한다.
     * 반드시 simulation_result INSERT와 한 트랜잭션에서 호출하고, APPLIED가 아니면 그 트랜잭션을 롤백한다.
     *
     * @param resultStatus COMPLETED 또는 FALLBACK
     * @return APPLIED, NOT_OWNED, DEADLINE_REACHED(이미 deadline이 지나 완료로 바꾸지 않음)
     */
    QueueUpdateResult completeOwned(String simulationId, long expectedVersion, SimulationStatus resultStatus,
                                    Instant updatedAt);

    /**
     * AI가 지원 불가라고 답한 작업 종료(소유자만, DB now() &lt; deadline_at일 때만, CONTRACT 5장 UNSUPPORTED·FAILED 종료 항목·deadline 항목):
     * status = UNSUPPORTED, current_step = NULL, failed_step = failedStep, error_jsonb = errorJson, dispatch_state = DONE,
     * lease_until = NULL, version + 1, updated_at = updatedAt. progress(마지막 0~99)와 ai_job_id는 보존한다. 결과 행은 만들지 않는다.
     *
     * @param failedStep AI가 알려 준 실패 단계. 모르면 null
     * @param errorJson  원인 error_jsonb(ApiError.error 형식). 원인 코드가 없으면 null
     * @return APPLIED, NOT_OWNED, DEADLINE_REACHED(이미 deadline이 지나 바꾸지 않음)
     */
    QueueUpdateResult finishUnsupported(String simulationId, long expectedVersion, SimulationStep failedStep, String errorJson,
                                        Instant updatedAt);

    /**
     * deadline 전(DB 시계)에만 FAILED로 끝낸다(소유자만). I04 UNSUPPORTED인데 원인이 없거나 허용 목록 밖인 경우용(O-02):
     * finishUnsupported와 같은 deadline 판정이라, deadline이 지난 뒤 받은 응답은 호출자가 FAILED+AI_TIMEOUT으로 끝낸다
     * (CONTRACT 5장 UNSUPPORTED·FAILED 종료 항목). status = FAILED, current_step = NULL, failed_step = failedStep,
     * error_jsonb = errorJson, dispatch_state = DONE, lease_until = NULL, version + 1, updated_at = updatedAt.
     * progress(마지막 0~99)와 ai_job_id는 보존한다.
     *
     * @param failedStep 실패 단계(FAILED라 필수)
     * @param errorJson  원인 error_jsonb(ApiError.error 형식, 필수)
     * @return APPLIED, NOT_OWNED, DEADLINE_REACHED(이미 deadline이 지나 바꾸지 않음)
     */
    QueueUpdateResult failBeforeDeadline(String simulationId, long expectedVersion, SimulationStep failedStep, String errorJson,
                                         Instant updatedAt);
}
