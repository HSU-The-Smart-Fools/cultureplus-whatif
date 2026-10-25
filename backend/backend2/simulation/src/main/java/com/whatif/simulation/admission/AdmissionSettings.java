package com.whatif.simulation.admission;

import java.time.Duration;

/**
 * P06 접수 설정 (CONTRACT 4장 DB worker 큐 항목·5장 deadline 항목의 로컬 시험 초기값).
 *
 * @param deadline    접수 후 서버 deadline (기본 180초). 초과하면 worker가 FAILED + AI_TIMEOUT
 * @param pollAfterMs 202 응답의 poll_after_ms (openapi minimum 500, examples/08 = 2000)
 */
public record AdmissionSettings(Duration deadline, int pollAfterMs) {

    public AdmissionSettings {
        if (deadline == null || deadline.isNegative() || deadline.isZero()) {
            throw new IllegalArgumentException("deadline must be positive: " + deadline);
        }
        if (pollAfterMs < 500) {
            throw new IllegalArgumentException("poll_after_ms must be >= 500 (openapi): " + pollAfterMs);
        }
    }
}
