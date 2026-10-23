package com.whatif.simulation.domain.simulation;

import com.whatif.simulation.domain.IllegalStateTransitionException;

import java.util.Objects;

/**
 * Simulation의 공개 상태·진행률·현재 단계·실패 단계·오류 코드 조합과 그 전이 규칙 (불변).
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
 * <p>B1·B2 합의 C2(CONTRACT 1.3.1 반영 전): steps[]는 저장하지 않고 이 값들로 계산한다. FAILED는 실패 단계(failedStep)를
 * 보존하고, QUEUED/RUNNING/COMPLETED/FALLBACK에는 실패 단계가 없다. UNSUPPORTED의 실패 단계 규칙은 미확정이라 제한하지 않는다.
 * (DB CHECK ck_simulation_failed_step_required / ck_simulation_failed_step_forbidden과 같은 규칙)
 *
 * <p>이 객체는 값 조합과 전이 순서만 검증한다. 결과 저장과 완료 전환의 원자성, 늦은 worker 차단(낙관적 version),
 * 동시 갱신은 DB 트랜잭션과 조건부 UPDATE가 보장해야 하며 이 코드가 보장하지 않는다.
 *
 * @param status      공개 상태
 * @param progress    0~100. 완료 계열만 100, 그 외 0~99
 * @param currentStep 진행 중 단계. terminal이면 null. 비종료 상태에서 null 허용 여부는 계약상 nullable
 * @param errorCode   오류 코드(status.error.code). FAILED는 필수, 완료 계열은 null
 * @param failedStep  FAILED로 끝난 단계. FAILED는 필수, QUEUED/RUNNING/COMPLETED/FALLBACK은 null, UNSUPPORTED는 제한 없음
 */
public record SimulationState(SimulationStatus status, int progress, SimulationStep currentStep, String errorCode,
                              SimulationStep failedStep) {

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
        if (status == SimulationStatus.FAILED && failedStep == null) {
            throw new IllegalArgumentException("FAILED requires a failedStep");
        }
        if ((!status.isTerminal() || status.hasResult()) && failedStep != null) {
            throw new IllegalArgumentException(status + " must not carry a failedStep");
        }
    }

    /** 실패 단계가 없는 상태(QUEUED/RUNNING/COMPLETED/FALLBACK, 실패 단계 없는 UNSUPPORTED)용. */
    public SimulationState(SimulationStatus status, int progress, SimulationStep currentStep, String errorCode) {
        this(status, progress, currentStep, errorCode, null);
    }

    /**
     * P06 접수 직후 상태. 초기 current_step 값은 계약에 명시되어 있지 않아 호출자가 정한다(null 허용).
     */
    public static SimulationState queued(SimulationStep initialStep) {
        return new SimulationState(SimulationStatus.QUEUED, MIN_PROGRESS, initialStep, null, null);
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
        return new SimulationState(status, newProgress, Objects.requireNonNull(step, "step"), null, null);
    }

    /** QUEUED → RUNNING (AI RUNNING 또는 AI 완료 후 SAVE_RESULT), RUNNING → RUNNING. */
    public SimulationState toRunning(SimulationStep step, int newProgress) {
        requireNonTerminal(SimulationStatus.RUNNING);
        requireInProgress(newProgress);
        return new SimulationState(SimulationStatus.RUNNING, newProgress, Objects.requireNonNull(step, "step"), null, null);
    }

    /** 결과 저장과 같은 트랜잭션에서 RUNNING(SAVE_RESULT) → COMPLETED. */
    public SimulationState toCompleted() {
        return toResultStatus(SimulationStatus.COMPLETED);
    }

    /** 결과 저장과 같은 트랜잭션에서 RUNNING(SAVE_RESULT) → FALLBACK. 대체 모델 검증은 결과 검증기의 책임. */
    public SimulationState toFallback() {
        return toResultStatus(SimulationStatus.FALLBACK);
    }

    /**
     * QUEUED/RUNNING → FAILED. 마지막 진행률(0~99)을 유지하고 원인 코드를 보존한다.
     * 실패 단계는 현재 단계(currentStep)다. 현재 단계가 null이면(QUEUED 초기 단계 미확정) 실패 단계를 정할 수 없으므로
     * {@link #toFailed(String, SimulationStep)}로 명시해야 한다.
     */
    public SimulationState toFailed(String code) {
        requireNonTerminal(SimulationStatus.FAILED);
        requireErrorCode(code);
        if (currentStep == null) {
            throw new IllegalArgumentException("currentStep is null; pass the failedStep explicitly");
        }
        return toFailed(code, currentStep);
    }

    /** QUEUED/RUNNING → FAILED. 실패 단계를 호출자가 명시한다. */
    public SimulationState toFailed(String code, SimulationStep failedStep) {
        requireNonTerminal(SimulationStatus.FAILED);
        requireErrorCode(code);
        return new SimulationState(SimulationStatus.FAILED, progress, null, code,
                Objects.requireNonNull(failedStep, "failedStep"));
    }

    /**
     * QUEUED/RUNNING → UNSUPPORTED. 마지막 진행률을 유지한다.
     * UNSUPPORTED의 error 필수 여부와 실패 단계 규칙은 계약 미확정이라 code는 null을 허용하고 실패 단계는 기록하지 않는다.
     */
    public SimulationState toUnsupported(String code) {
        return toUnsupported(code, null);
    }

    /** QUEUED/RUNNING → UNSUPPORTED. AI가 실패 단계를 알려 준 경우에만 failedStep을 기록한다(null 허용). */
    public SimulationState toUnsupported(String code, SimulationStep failedStep) {
        requireNonTerminal(SimulationStatus.UNSUPPORTED);
        return new SimulationState(SimulationStatus.UNSUPPORTED, progress, null, code, failedStep);
    }

    private SimulationState toResultStatus(SimulationStatus target) {
        requireNonTerminal(target);
        if (status != SimulationStatus.RUNNING || currentStep != SimulationStep.SAVE_RESULT) {
            throw new IllegalStateTransitionException(describe(), target,
                    "results are published only from RUNNING + SAVE_RESULT");
        }
        return new SimulationState(target, COMPLETED_PROGRESS, null, null, null);
    }

    private void requireNonTerminal(Object target) {
        if (status.isTerminal()) {
            throw new IllegalStateTransitionException(status, target, "terminal status must not be overwritten");
        }
    }

    private static void requireErrorCode(String code) {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("FAILED requires an errorCode");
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
