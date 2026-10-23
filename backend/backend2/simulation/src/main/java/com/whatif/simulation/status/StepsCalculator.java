package com.whatif.simulation.status;

import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * P07 steps[] 계산 (B1·B2 합의 C2: steps는 저장하지 않고 status·current_step·failed_step으로 계산). 순서는 항상
 * DISPATCH → PREDICT → SAVE_RESULT. 결과마다 근거가 계약으로 확정된 것인지(CONFIRMED) 미확정이라 잠정으로 정한 것인지
 * (PROVISIONAL)를 함께 돌려준다. 잠정 규칙은 CONTRACT 1.3.1 확정 시 이 클래스만 바꾸면 된다.
 *
 * <p>CONFIRMED (CONTRACT 51~54행, examples/09·10·23):
 * <ul>
 *   <li>RUNNING + current_step X: X 앞 COMPLETED, X RUNNING, X 뒤 PENDING (examples/09: SAVE_RESULT)</li>
 *   <li>COMPLETED·FALLBACK: 모두 COMPLETED (examples/10; FALLBACK도 결과 저장까지 끝난 완료 계열, CONTRACT 52행)</li>
 *   <li>FAILED + failed_step X: X 앞 COMPLETED, X FAILED, X 뒤 SKIPPED (examples/23: PREDICT)</li>
 * </ul>
 * <p>PROVISIONAL (계약 미확정 — db-drafts README 미확정 1·2·3):
 * <ul>
 *   <li>QUEUED: 모두 PENDING (QUEUED의 current_step·단계 규칙 미확정)</li>
 *   <li>RUNNING + current_step 없음: PREDICT를 RUNNING으로 본다(AI RUNNING ⇒ Public RUNNING, CONTRACT 51행. SAVE_RESULT는
 *       AI 완료 후에만 쓰므로). 단계 이름이 저장되지 않은 경우의 표시 규칙은 미확정</li>
 *   <li>UNSUPPORTED + failed_step X: FAILED와 같은 모양. failed_step 없음: 모두 SKIPPED (UNSUPPORTED steps 규칙 미확정)</li>
 * </ul>
 */
public final class StepsCalculator {

    public enum Basis { CONFIRMED, PROVISIONAL }

    public record Step(SimulationStep code, String status) {
    }

    public record Steps(List<Step> steps, Basis basis) {
    }

    private static final SimulationStep[] ORDER = {SimulationStep.DISPATCH, SimulationStep.PREDICT, SimulationStep.SAVE_RESULT};

    private StepsCalculator() {
    }

    public static Steps calculate(SimulationStatus status, SimulationStep currentStep, SimulationStep failedStep) {
        Objects.requireNonNull(status, "status");
        return switch (status) {
            case RUNNING -> currentStep != null
                    ? new Steps(around(currentStep, "COMPLETED", "RUNNING", "PENDING"), Basis.CONFIRMED)
                    : new Steps(around(SimulationStep.PREDICT, "COMPLETED", "RUNNING", "PENDING"), Basis.PROVISIONAL);
            case COMPLETED, FALLBACK -> new Steps(all("COMPLETED"), Basis.CONFIRMED);
            case FAILED -> new Steps(around(Objects.requireNonNull(failedStep, "FAILED requires failed_step (C2)"),
                    "COMPLETED", "FAILED", "SKIPPED"), Basis.CONFIRMED);
            case QUEUED -> new Steps(all("PENDING"), Basis.PROVISIONAL);
            case UNSUPPORTED -> failedStep != null
                    ? new Steps(around(failedStep, "COMPLETED", "FAILED", "SKIPPED"), Basis.PROVISIONAL)
                    : new Steps(all("SKIPPED"), Basis.PROVISIONAL);
        };
    }

    private static List<Step> around(SimulationStep pivot, String before, String at, String after) {
        List<Step> steps = new ArrayList<>(3);
        for (SimulationStep s : ORDER) {
            int cmp = Integer.compare(s.ordinal(), pivot.ordinal());
            steps.add(new Step(s, cmp < 0 ? before : cmp == 0 ? at : after));
        }
        return List.copyOf(steps);
    }

    private static List<Step> all(String stepStatus) {
        List<Step> steps = new ArrayList<>(3);
        for (SimulationStep s : ORDER) {
            steps.add(new Step(s, stepStatus));
        }
        return List.copyOf(steps);
    }
}
