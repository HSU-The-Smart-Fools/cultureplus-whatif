package com.whatif.simulation.domain.simulation;

import java.time.Duration;
import java.util.Objects;

/**
 * 실패 후 재시도 간격 (CONTRACT 4장 DB worker 큐 항목: 재시도 간격 2/4/8초 후 최대 10초, deadline이 상한).
 *
 * <p>간격 = min(initial × 2^이전 재시도 횟수, max). 기본값 2초·10초면 2, 4, 8, 10, 10, … 초다.
 * deadline 상한은 DB 시계로 판단해야 하므로 이 클래스가 아니라 재시도 예약 UPDATE가 적용한다.
 * 최대 재시도 횟수는 계약에 없으므로 두지 않는다(deadline이 유일한 상한).
 */
public final class RetryBackoff {

    private static final RetryBackoff CONTRACT_DEFAULT = new RetryBackoff(Duration.ofSeconds(2), Duration.ofSeconds(10));

    private final Duration initial;
    private final Duration max;

    public RetryBackoff(Duration initial, Duration max) {
        Objects.requireNonNull(initial, "initial");
        Objects.requireNonNull(max, "max");
        if (initial.isNegative() || initial.isZero()) {
            throw new IllegalArgumentException("initial must be positive: " + initial);
        }
        if (max.compareTo(initial) < 0) {
            throw new IllegalArgumentException("max must not be shorter than initial: " + max + " < " + initial);
        }
        this.initial = initial;
        this.max = max;
    }

    /** 로컬 시험 초기 설정(2초 시작, 최대 10초). */
    public static RetryBackoff contractDefault() {
        return CONTRACT_DEFAULT;
    }

    /**
     * 이번에 예약할 재시도의 대기 시간.
     *
     * @param retriesSoFar 지금까지 예약한 재시도 횟수(simulation.attempts). 0이면 첫 재시도
     */
    public Duration delayAfter(int retriesSoFar) {
        if (retriesSoFar < 0) {
            throw new IllegalArgumentException("retriesSoFar must not be negative: " + retriesSoFar);
        }
        Duration delay = initial;
        for (int i = 0; i < retriesSoFar && delay.compareTo(max) < 0; i++) {
            delay = delay.multipliedBy(2);
        }
        return delay.compareTo(max) > 0 ? max : delay;
    }

    @Override
    public String toString() {
        return "RetryBackoff[" + initial + " x2, max " + max + "]";
    }
}
