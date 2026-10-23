package com.whatif.simulation.domain.simulation;

import java.util.Objects;

/**
 * Worker 내부 진행 상태 (simulation.dispatch_state). Public 상태(6개)로 노출하지 않는다.
 *
 * <p>B1·B2 합의 C4(CONTRACT 1.3.1 반영 전):
 * <ul>
 *   <li>PENDING: AI Job 생성 전 또는 I03 안전 재시도 대기. ai_job_id가 없다.</li>
 *   <li>POLLING: ai_job_id가 있고 I04/I05로 기존 Job을 조회한다.</li>
 *   <li>DONE: Public 상태가 COMPLETED/FALLBACK/UNSUPPORTED/FAILED다.</li>
 * </ul>
 * worker 소유권(누가 처리 중인지)은 이 값이 아니라 lease_until과 version으로 관리한다.
 * DB CHECK ck_simulation_dispatch_done / ck_simulation_dispatch_pending_no_job / ck_simulation_dispatch_polling_has_job과 같은 규칙이다.
 */
public enum DispatchState {
    PENDING,
    POLLING,
    DONE;

    /** DONE ⇔ Public terminal 상태, PENDING ⇒ ai_job_id 없음, POLLING ⇒ ai_job_id 있음. DONE은 ai_job_id 유무를 묻지 않는다. */
    public boolean isConsistentWith(SimulationStatus status, boolean aiJobAssigned) {
        Objects.requireNonNull(status, "status");
        if ((this == DONE) != status.isTerminal()) {
            return false;
        }
        return switch (this) {
            case PENDING -> !aiJobAssigned;
            case POLLING -> aiJobAssigned;
            case DONE -> true;
        };
    }

    /** {@link #isConsistentWith}가 false면 IllegalArgumentException. */
    public void requireConsistentWith(SimulationStatus status, boolean aiJobAssigned) {
        if (!isConsistentWith(status, aiJobAssigned)) {
            throw new IllegalArgumentException("dispatch_state " + this + " is inconsistent with status " + status
                    + (aiJobAssigned ? " and an assigned ai_job_id" : " and no ai_job_id"));
        }
    }
}
