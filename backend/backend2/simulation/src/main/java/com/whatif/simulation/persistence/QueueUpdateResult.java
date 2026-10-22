package com.whatif.simulation.persistence;

import java.util.Objects;
import java.util.Optional;

/**
 * 재시도·폴링 예약과 deadline 종료의 결과. 갱신하지 못한 이유를 호출자(worker)가 구분할 수 있게 한다.
 *
 * <p>이유 판정은 조건부 UPDATE가 0건일 때 같은 행을 다시 읽어 한다. 그 사이 다른 세션이 행을 바꿨을 수 있으므로
 * 이유는 안내용이다. 안전성은 모든 갱신의 소유자 조건(version·비종료·유효 lease)이 보장한다.
 *
 * @param outcome 결과
 * @param row     APPLIED면 갱신 후 행, 그 외에는 null
 */
public record QueueUpdateResult(Outcome outcome, SimulationRow row) {

    public enum Outcome {
        /** 갱신했다. row.version()이 다음 소유자 갱신의 기대 version이다(예약 후에는 lease가 없으므로 다시 claim해야 한다). */
        APPLIED,
        /** 소유권이 없다: version 불일치, lease 없음·만료, 종료 상태, 없는 행. worker는 이 작업에서 손을 뗀다. */
        NOT_OWNED,
        /** 소유자이지만 DB 시계로 deadline이 지나 예약하지 않았다. worker는 deadline 종료(FAILED+AI_TIMEOUT)로 넘어간다. */
        DEADLINE_REACHED,
        /** 소유자이지만 DB 시계로 deadline 전이라 deadline 종료를 하지 않았다. */
        DEADLINE_NOT_REACHED
    }

    public QueueUpdateResult {
        Objects.requireNonNull(outcome, "outcome");
        if ((outcome == Outcome.APPLIED) != (row != null)) {
            throw new IllegalArgumentException("row must be present exactly when outcome is APPLIED");
        }
    }

    public static QueueUpdateResult applied(SimulationRow row) {
        return new QueueUpdateResult(Outcome.APPLIED, Objects.requireNonNull(row, "row"));
    }

    public static QueueUpdateResult of(Outcome outcome) {
        return new QueueUpdateResult(outcome, null);
    }

    public boolean applied() {
        return outcome == Outcome.APPLIED;
    }

    public Optional<SimulationRow> updatedRow() {
        return Optional.ofNullable(row);
    }
}
