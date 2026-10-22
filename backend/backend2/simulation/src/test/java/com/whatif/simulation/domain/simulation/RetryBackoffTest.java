package com.whatif.simulation.domain.simulation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RetryBackoffTest {

    private final RetryBackoff backoff = RetryBackoff.contractDefault();

    @Test
    @DisplayName("계약 기본값: 2, 4, 8초 후 최대 10초")
    void contractSequence() {
        assertEquals(Duration.ofSeconds(2), backoff.delayAfter(0));
        assertEquals(Duration.ofSeconds(4), backoff.delayAfter(1));
        assertEquals(Duration.ofSeconds(8), backoff.delayAfter(2));
        assertEquals(Duration.ofSeconds(10), backoff.delayAfter(3));
        assertEquals(Duration.ofSeconds(10), backoff.delayAfter(4));
    }

    @Test
    @DisplayName("재시도 횟수가 매우 커도 최대값에서 멈춘다(오버플로 없음, 횟수 상한 없음)")
    void largeRetryCountStaysAtMax() {
        assertEquals(Duration.ofSeconds(10), backoff.delayAfter(Integer.MAX_VALUE));
    }

    @Test
    @DisplayName("설정값: 시작 500ms, 최대 3s → 0.5, 1, 2, 3, 3")
    void customValues() {
        RetryBackoff custom = new RetryBackoff(Duration.ofMillis(500), Duration.ofSeconds(3));
        assertEquals(Duration.ofMillis(500), custom.delayAfter(0));
        assertEquals(Duration.ofMillis(1000), custom.delayAfter(1));
        assertEquals(Duration.ofMillis(2000), custom.delayAfter(2));
        assertEquals(Duration.ofSeconds(3), custom.delayAfter(3));
        assertEquals(Duration.ofSeconds(3), custom.delayAfter(10));
    }

    @Test
    @DisplayName("잘못된 값: 음수 횟수, 0 이하 시작값, 최대 < 시작")
    void invalidValues() {
        assertThrows(IllegalArgumentException.class, () -> backoff.delayAfter(-1));
        assertThrows(IllegalArgumentException.class, () -> new RetryBackoff(Duration.ZERO, Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new RetryBackoff(Duration.ofSeconds(5), Duration.ofSeconds(1)));
    }
}
