package com.whatif.simulation.persistence;

import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.SimulationState;

import java.time.Instant;
import java.util.Objects;

/**
 * lease를 가진 worker가 쓰는 Public 상태 변경 한 건. 전이 순서는 도메인 {@link SimulationState}가 검증하고,
 * 행 일관성(C2·C4 등)은 DB CHECK가 최종 보장한다.
 *
 * @param state         새 status·progress·current_step·failed_step (errorCode는 errorJson의 code와 같아야 한다)
 * @param errorJson     error_jsonb (object). state.errorCode()가 null이면 null
 * @param dispatchState 새 dispatch_state
 * @param aiJobId       I03이 준 ai_job_id. 이미 저장된 값이 있으면 덮어쓰지 않는다(null이면 기존 값 유지)
 * @param updatedAt     updated_at (애플리케이션 시계, created_at과 같은 시계)
 */
public record SimulationStateChange(SimulationState state, String errorJson, DispatchState dispatchState, String aiJobId,
                                    Instant updatedAt) {

    public SimulationStateChange {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(dispatchState, "dispatchState");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if ((state.errorCode() == null) != (errorJson == null)) {
            throw new IllegalArgumentException("errorJson must be present exactly when state has an errorCode");
        }
    }
}
