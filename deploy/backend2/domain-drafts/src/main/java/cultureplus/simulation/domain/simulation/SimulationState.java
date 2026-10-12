package cultureplus.simulation.domain.simulation;

import cultureplus.simulation.domain.IllegalStateTransitionException;

import java.util.Objects;

/**
 * Simulation의 공개 상태·진행률·현재 단계·오류 코드 조합과 그 전이 규칙 (불변).
 *
 * <p>계약 근거(CONTRACT v1.3 5장, 부록 D 5):
 * <ul>
 *   <li>AI COMPLETED/FALLBACK 이후에도 결과 저장 전까지 RUNNING + SAVE_RESULT + progress ≤ 99.</li>
 *   <li>결과 저장과 COMPLETED/FALLBACK 전환 후 progress=100, error=null.</li>
 *   <li>QUEUED/RUNNING은 UNSUPPORTED/FAILED로 종료할 수 있다. 실패 진행률은 마지막 0~99 값을 보존.</li>
 *   <li>terminal에서는 current_step=null. terminal 상태는 덮어쓰지 않는다.</li>
 *   <li>접수 후 장애의 원인은 status.error.code에 보존한다.</li>
 * </ul>
 *
 * <p>이 객체는 값 조합과 전이 순서만 검증한다. 결과 저장과 완료 전환의 원자성, 늦은 worker 차단(낙관적 version),
 * 동시 갱신은 DB 트랜잭션과 조건부 UPDATE가 보장해야 하며 이 코드가 보장하지 않는다.
 *
 * @param status      공개 상태
 * @param progress    0~100. 완료 계열만 100, 그 외 0~99
 * @param currentStep 진행 중 단계. terminal이면 null. 비종료 상태에서 null 허용 여부는 계약상 nullable
 * @param errorCode   오류 코드(status.error.code). FAILED는 필수, 완료 계열은 null
 */
public record SimulationState(SimulationStatus status, int progress, SimulationStep currentStep, String errorCode) {

    public static final int MIN_PROGRESS = 0;
    public static final int MAX_IN_PROGRESS = 99;
    public static final int COMPLETED_PROGRESS = 100;

    public SimulationState {
        Objects.requireNonNull(status, "status");
        if (progress < MIN_PROGRESS || progress > COMPLETED_PROGRESS) {
            throw new IllegalArgumentException("progress must be between 0 and 100: " + progress);
        }
        if (status.hasResult() != (progress == COMPLETED_PROGRESS)) {
            throw new IllegalArgumentException("progress must be 100 exactly when status is COMPLETED/FALLBACK: "
                    + status + " " + progress);
        }
        if (status.isTerminal() && currentStep != null) {
            throw new IllegalArgumentException("currentStep must be null in terminal status " + status);
        }
        if (errorCode != null && errorCode.isBlank()) {
            throw new IllegalArgumentException("errorCode must be null or non-blank");
        }
        if (status == SimulationStatus.FAILED && errorCode == null) {
            throw new IllegalArgumentException("FAILED requires an errorCode");
        }
        if (status.hasResult() && errorCode != null) {
            throw new IllegalArgumentException(status + " must not carry an errorCode");
        }
    }

    /**
     * P06 접수 직후 상태. 초기 current_step 값은 계약에 명시되어 있지 않아 호출자가 정한다(null 허용).
     */
    public static SimulationState queued(SimulationStep initialStep) {
        return new SimulationState(SimulationStatus.QUEUED, MIN_PROGRESS, initialStep, null);
    }

    public boolean isTerminal() {
        return status.isTerminal();
    }

    /**
     * 상태를 유지한 채 단계·진행률만 갱신 (QUEUED 또는 RUNNING).
     * RUNNING → QUEUED 복귀는 계약에 없으므로 그런 전이 메서드는 제공하지 않는다.
     */
    public SimulationState advance(SimulationStep step, int newProgress) {
        requireNonTerminal(status);
        requireInProgress(newProgress);
        return new SimulationState(status, newProgress, Objects.requireNonNull(step, "step"), null);
    }

    /** QUEUED → RUNNING (AI RUNNING 또는 AI 완료 후 SAVE_RESULT), RUNNING → RUNNING. */
    public SimulationState toRunning(SimulationStep step, int newProgress) {
        requireNonTerminal(SimulationStatus.RUNNING);
        requireInProgress(newProgress);
        return new SimulationState(SimulationStatus.RUNNING, newProgress, Objects.requireNonNull(step, "step"), null);
    }

    /** 결과 저장과 같은 트랜잭션에서 RUNNING(SAVE_RESULT) → COMPLETED. */
    public SimulationState toCompleted() {
        return toResultStatus(SimulationStatus.COMPLETED);
    }

    /** 결과 저장과 같은 트랜잭션에서 RUNNING(SAVE_RESULT) → FALLBACK. 대체 모델 검증은 결과 검증기의 책임. */
    public SimulationState toFallback() {
        return toResultStatus(SimulationStatus.FALLBACK);
    }

    /** QUEUED/RUNNING → FAILED. 마지막 진행률(0~99)을 유지하고 원인 코드를 보존한다. */
    public SimulationState toFailed(String code) {
        requireNonTerminal(SimulationStatus.FAILED);
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("FAILED requires an errorCode");
        }
        return new SimulationState(SimulationStatus.FAILED, progress, null, code);
    }

    /**
     * QUEUED/RUNNING → UNSUPPORTED. 마지막 진행률을 유지한다.
     * UNSUPPORTED의 error 필수 여부는 계약 미확정이라 code는 null을 허용한다.
     */
    public SimulationState toUnsupported(String code) {
        requireNonTerminal(SimulationStatus.UNSUPPORTED);
        return new SimulationState(SimulationStatus.UNSUPPORTED, progress, null, code);
    }

    private SimulationState toResultStatus(SimulationStatus target) {
        requireNonTerminal(target);
        if (status != SimulationStatus.RUNNING || currentStep != SimulationStep.SAVE_RESULT) {
            throw new IllegalStateTransitionException(describe(), target,
                    "results are published only from RUNNING + SAVE_RESULT");
        }
        return new SimulationState(target, COMPLETED_PROGRESS, null, null);
    }

    private void requireNonTerminal(Object target) {
        if (status.isTerminal()) {
            throw new IllegalStateTransitionException(status, target, "terminal status must not be overwritten");
        }
    }

    private static void requireInProgress(int value) {
        if (value < MIN_PROGRESS || value > MAX_IN_PROGRESS) {
            throw new IllegalArgumentException("progress before result is saved must be 0..99: " + value);
        }
    }

    private String describe() {
        return status + (currentStep == null ? "" : "(" + currentStep + ")");
    }
}
