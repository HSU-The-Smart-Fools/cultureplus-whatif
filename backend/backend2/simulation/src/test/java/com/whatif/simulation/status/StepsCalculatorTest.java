package com.whatif.simulation.status;

import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.status.StepsCalculator.Basis;
import com.whatif.simulation.status.StepsCalculator.Steps;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * CONFIRMED 규칙은 examples/09·10·23과 대조한다. PROVISIONAL 규칙은 계약 미확정이라 '현재 잠정값'으로만 고정한다
 * (계약 확정 시 바꿀 대상이며, 계약값이라고 주장하지 않는다).
 */
class StepsCalculatorTest {

    private static List<String> statuses(Steps s) {
        return s.steps().stream().map(StepsCalculator.Step::status).toList();
    }

    @Test
    @DisplayName("단계 순서는 항상 DISPATCH → PREDICT → SAVE_RESULT")
    void fixedOrder() {
        for (SimulationStatus status : SimulationStatus.values()) {
            SimulationStep failed = status == SimulationStatus.FAILED ? SimulationStep.PREDICT : null;
            Steps s = StepsCalculator.calculate(status, null, failed);
            assertEquals(List.of(SimulationStep.DISPATCH, SimulationStep.PREDICT, SimulationStep.SAVE_RESULT),
                    s.steps().stream().map(StepsCalculator.Step::code).toList(), status.name());
        }
    }

    // ---------------- CONFIRMED ----------------

    @Test
    @DisplayName("[확정] RUNNING + SAVE_RESULT = examples/09 (COMPLETED, COMPLETED, RUNNING)")
    void example09() {
        Steps s = StepsCalculator.calculate(SimulationStatus.RUNNING, SimulationStep.SAVE_RESULT, null);
        assertEquals(List.of("COMPLETED", "COMPLETED", "RUNNING"), statuses(s));
        assertEquals(Basis.CONFIRMED, s.basis());
    }

    @Test
    @DisplayName("[확정] RUNNING + DISPATCH·PREDICT: 앞 COMPLETED, 현재 RUNNING, 뒤 PENDING")
    void runningOtherSteps() {
        assertEquals(List.of("RUNNING", "PENDING", "PENDING"),
                statuses(StepsCalculator.calculate(SimulationStatus.RUNNING, SimulationStep.DISPATCH, null)));
        assertEquals(List.of("COMPLETED", "RUNNING", "PENDING"),
                statuses(StepsCalculator.calculate(SimulationStatus.RUNNING, SimulationStep.PREDICT, null)));
    }

    @Test
    @DisplayName("[확정] COMPLETED·FALLBACK = examples/10 (모두 COMPLETED)")
    void example10() {
        for (SimulationStatus status : List.of(SimulationStatus.COMPLETED, SimulationStatus.FALLBACK)) {
            Steps s = StepsCalculator.calculate(status, null, null);
            assertEquals(List.of("COMPLETED", "COMPLETED", "COMPLETED"), statuses(s), status.name());
            assertEquals(Basis.CONFIRMED, s.basis());
        }
    }

    @Test
    @DisplayName("[확정] FAILED + PREDICT = examples/23 (COMPLETED, FAILED, SKIPPED), 다른 실패 단계도 같은 규칙")
    void example23() {
        Steps s = StepsCalculator.calculate(SimulationStatus.FAILED, null, SimulationStep.PREDICT);
        assertEquals(List.of("COMPLETED", "FAILED", "SKIPPED"), statuses(s));
        assertEquals(Basis.CONFIRMED, s.basis());
        assertEquals(List.of("FAILED", "SKIPPED", "SKIPPED"),
                statuses(StepsCalculator.calculate(SimulationStatus.FAILED, null, SimulationStep.DISPATCH)));
        assertEquals(List.of("COMPLETED", "COMPLETED", "FAILED"),
                statuses(StepsCalculator.calculate(SimulationStatus.FAILED, null, SimulationStep.SAVE_RESULT)));
    }

    @Test
    @DisplayName("[확정 O-02] UNSUPPORTED는 failed_step이 있는 FAILED와 같은 모양, failed_step 없으면 PREDICT")
    void unsupportedLikeFailed() {
        Steps withStep = StepsCalculator.calculate(SimulationStatus.UNSUPPORTED, null, SimulationStep.PREDICT);
        assertEquals(Basis.CONFIRMED, withStep.basis());
        assertEquals(List.of("COMPLETED", "FAILED", "SKIPPED"), statuses(withStep));
        assertEquals(List.of("FAILED", "SKIPPED", "SKIPPED"),
                statuses(StepsCalculator.calculate(SimulationStatus.UNSUPPORTED, null, SimulationStep.DISPATCH)));

        Steps noStep = StepsCalculator.calculate(SimulationStatus.UNSUPPORTED, null, null);
        assertEquals(Basis.CONFIRMED, noStep.basis());
        assertEquals(List.of("COMPLETED", "FAILED", "SKIPPED"), statuses(noStep));
    }

    // ---------------- PROVISIONAL ----------------

    @Test
    @DisplayName("[잠정] QUEUED, current_step 없는 RUNNING은 PROVISIONAL로 표시된다(현재 잠정값 고정)")
    void provisionalCombinationsAreMarked() {
        Steps queued = StepsCalculator.calculate(SimulationStatus.QUEUED, null, null);
        assertEquals(Basis.PROVISIONAL, queued.basis());
        assertEquals(List.of("PENDING", "PENDING", "PENDING"), statuses(queued));

        Steps runningNoStep = StepsCalculator.calculate(SimulationStatus.RUNNING, null, null);
        assertEquals(Basis.PROVISIONAL, runningNoStep.basis());
        assertEquals(List.of("COMPLETED", "RUNNING", "PENDING"), statuses(runningNoStep));
    }

    @Test
    @DisplayName("poll_after_ms: 종료 상태 0(examples/10·23, CONTRACT 52행), 진행 중 설정값")
    void pollAfter() {
        PollAfterPolicy p = new PollAfterPolicy(2000);
        assertEquals(2000, p.pollAfterMs(SimulationStatus.QUEUED));
        assertEquals(2000, p.pollAfterMs(SimulationStatus.RUNNING));
        for (SimulationStatus terminal : List.of(SimulationStatus.COMPLETED, SimulationStatus.FALLBACK,
                SimulationStatus.FAILED, SimulationStatus.UNSUPPORTED)) {
            assertEquals(0, p.pollAfterMs(terminal), terminal.name());
        }
    }
}
