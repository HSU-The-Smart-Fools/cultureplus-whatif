package com.whatif.simulation.status;

import com.whatif.simulation.domain.simulation.SimulationStatus;

/**
 * P07 poll_after_ms. 계산 규칙이 계약으로 확정되면 이 클래스만 바꾼다.
 *
 * <ul>
 *   <li>종료 상태(COMPLETED·FALLBACK·FAILED·UNSUPPORTED): 0 — CONTRACT 5장 결과 저장 항목(완료 후 0), examples/10·23.
 *       UNSUPPORTED는 예시가 없지만 같은 종료 상태라 더 볼 것이 없다.</li>
 *   <li>QUEUED·RUNNING: 고정값(기본 2000ms) — examples/09·08, worker tick 2초(CONTRACT 4장 DB worker 큐 항목). 동적 계산은 하지 않는다.</li>
 * </ul>
 */
public final class PollAfterPolicy {

    private final int inProgressMs;

    public PollAfterPolicy(int inProgressMs) {
        if (inProgressMs < 1) {
            throw new IllegalArgumentException("poll_after_ms for in-progress states must be positive: " + inProgressMs);
        }
        this.inProgressMs = inProgressMs;
    }

    public int pollAfterMs(SimulationStatus status) {
        return status.isTerminal() ? 0 : inProgressMs;
    }
}
