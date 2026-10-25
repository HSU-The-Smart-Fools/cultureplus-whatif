package com.whatif.simulation.worker;

import com.whatif.simulation.domain.simulation.RetryBackoff;

import java.time.Duration;
import java.util.Objects;

/**
 * worker 실행 설정 (CONTRACT 4장 DB worker 큐 항목의 로컬 시험 초기값: lease 30초, tick 2초, 재시도 2/4/8/10초).
 *
 * @param maxConcurrentJobs 한 tick에 claim·동시 처리하는 최대 작업 수(= 처리 스레드 수)
 * @param lease             claim·I03 직전 연장에 쓰는 lease 길이. AI 호출 timeout보다 충분히 길어야 한다
 * @param pollInterval      정상 폴링 간격(I04 다시 조회까지)
 * @param backoff           실패 후 재시도 간격
 * @param i03ResendAllowed  I03 재전송 허용. CONTRACT 4장 I03 멱등 항목: AI의 I03 멱등 보장이 구현·시험된 뒤에만 true로 바꾼다
 */
public record WorkerSettings(int maxConcurrentJobs, Duration lease, Duration pollInterval, RetryBackoff backoff,
                             boolean i03ResendAllowed) {

    public WorkerSettings {
        if (maxConcurrentJobs < 1) {
            throw new IllegalArgumentException("maxConcurrentJobs must be positive: " + maxConcurrentJobs);
        }
        requirePositive(lease, "lease");
        requirePositive(pollInterval, "pollInterval");
        Objects.requireNonNull(backoff, "backoff");
    }

    private static void requirePositive(Duration d, String name) {
        if (d == null || d.isNegative() || d.isZero()) {
            throw new IllegalArgumentException(name + " must be positive: " + d);
        }
    }
}
