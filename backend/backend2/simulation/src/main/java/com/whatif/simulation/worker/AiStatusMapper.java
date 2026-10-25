package com.whatif.simulation.worker;

import com.whatif.aiclient.dto.AiDtos.JobStatus;
import com.whatif.aiclient.dto.AiDtos.Step;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.simulation.domain.simulation.SimulationState;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.domain.simulation.UnsupportedCause;

import java.util.List;
import java.util.Objects;

/**
 * I04 AI 상태 → Public 상태 결정 (CONTRACT 5장). DB를 모르는 순수 함수.
 *
 * <ul>
 *   <li>ACCEPTED/QUEUED → Public QUEUED. 이미 RUNNING이면 되돌리지 않는다(도메인에 RUNNING→QUEUED 전이 없음).
 *       QUEUED의 current_step 규칙은 미확정이라 바꾸지 않는다.</li>
 *   <li>RUNNING → RUNNING. 단계는 AI steps 중 RUNNING인 것, 없으면 현재 값 유지(추측하지 않음).
 *       progress = max(현재, min(AI, 99)) — 결과 저장 전 100 금지, 공개 진행률이 줄지 않게.</li>
 *   <li>COMPLETED/FALLBACK → RUNNING + SAVE_RESULT + progress ≤ 99. 결과 저장(I05)과 완료 전환은 다음 단계.</li>
 *   <li>FAILED → FAILED. error.code가 계약 코드면 그대로, 아니면 SIMULATION_FAILED. 실패 단계는 {@link #failedStep}.</li>
 *   <li>UNSUPPORTED → 원인 AI error.code가 허용 목록({@link UnsupportedCause}) 안이면 그 코드로 UNSUPPORTED 종료
 *       (CONTRACT 5장 UNSUPPORTED·FAILED 종료 항목, O-02). 원인이 없거나 목록 밖이면 코드를 바꾸거나 만들지 않고
 *       FAILED + AI_RESPONSE_INVALID. 두 경우 모두 실패 단계는 AI steps의 FAILED 단계, 없으면 PREDICT.
 *       연결 오류·timeout 같은 통신 장애는 I04 응답이 아니라 예외라서 여기로 오지 않는다.</li>
 *   <li>그 외 값·알 수 없는 단계 코드 → INVALID(응답 불일치).</li>
 * </ul>
 */
final class AiStatusMapper {

    enum Kind { KEEP, UPDATE, WAIT_FOR_RESULT, FAIL, UNSUPPORTED, INVALID }

    record Decision(Kind kind, SimulationState newState, ApiErrorCode failCode, SimulationStep failedStep) {
    }

    private AiStatusMapper() {
    }

    static Decision decide(SimulationState current, boolean aiJobAssigned, JobStatus status) {
        Objects.requireNonNull(current, "current");
        if (status == null || status.status() == null) {
            return invalid();
        }
        SimulationStep runningStep;
        SimulationStep aiFailedStep;
        try {
            runningStep = stepWithStatus(status.steps(), "RUNNING");
            aiFailedStep = stepWithStatus(status.steps(), "FAILED");
        } catch (IllegalArgumentException | NullPointerException e) {   // 정의 외·null 단계 코드
            return invalid();
        }
        int aiProgress = Math.max(SimulationState.MIN_PROGRESS, Math.min(status.progress(), SimulationState.MAX_IN_PROGRESS));
        int progress = Math.max(current.progress(), aiProgress);

        switch (status.status()) {
            case "ACCEPTED", "QUEUED":
                return new Decision(Kind.KEEP, current, null, null);
            case "RUNNING": {
                SimulationStep step = runningStep != null ? runningStep : current.currentStep();
                SimulationState next = new SimulationState(SimulationStatus.RUNNING, progress, step, null);
                return next.equals(current) ? new Decision(Kind.KEEP, current, null, null)
                        : new Decision(Kind.UPDATE, next, null, null);
            }
            case "COMPLETED", "FALLBACK": {
                SimulationState next = new SimulationState(SimulationStatus.RUNNING,
                        Math.max(current.progress(), SimulationState.MAX_IN_PROGRESS), SimulationStep.SAVE_RESULT, null);
                return new Decision(Kind.WAIT_FOR_RESULT, next, null, null);
            }
            case "FAILED": {
                Object aiCode = status.error() == null ? null : status.error().get("code");
                ApiErrorCode code = AiJson.publicCode(aiCode);
                SimulationStep step = aiFailedStep != null ? aiFailedStep : failedStep(current, aiJobAssigned);
                return new Decision(Kind.FAIL, null, code != null ? code : ApiErrorCode.SIMULATION_FAILED, step);
            }
            case "UNSUPPORTED": {
                Object aiCode = status.error() == null ? null : status.error().get("code");
                SimulationStep step = aiFailedStep != null ? aiFailedStep : UnsupportedCause.DEFAULT_FAILED_STEP;
                ApiErrorCode cause = unsupportedCode(aiCode);
                return cause != null
                        ? new Decision(Kind.UNSUPPORTED, null, cause, step)
                        : new Decision(Kind.FAIL, null, ApiErrorCode.AI_RESPONSE_INVALID, step);
            }
            default:
                return invalid();
        }
    }

    /**
     * 실패 단계를 AI가 알려 주지 않았을 때: 진행 중 단계가 있으면 그 단계, 없으면 I03 접수 여부로 판단한다.
     * ai_job_id가 있으면 DISPATCH는 끝났으므로 PREDICT(examples/23: DISPATCH COMPLETED, PREDICT FAILED), 없으면 DISPATCH.
     */
    static SimulationStep failedStep(SimulationState current, boolean aiJobAssigned) {
        if (current.currentStep() != null) {
            return current.currentStep();
        }
        return aiJobAssigned ? SimulationStep.PREDICT : SimulationStep.DISPATCH;
    }

    /** UNSUPPORTED 원인 코드: 허용 목록 4개만. 그 외(없음·목록 밖)는 null(새 코드를 만들지 않는다). */
    static ApiErrorCode unsupportedCode(Object aiCode) {
        return UnsupportedCause.isAllowed(aiCode) ? AiJson.publicCode(aiCode) : null;
    }

    private static SimulationStep stepWithStatus(List<Step> steps, String stepStatus) {
        if (steps == null) {
            return null;
        }
        for (Step s : steps) {
            if (s != null && stepStatus.equals(s.status())) {
                return SimulationStep.valueOf(s.code());   // 정의 외 코드는 IllegalArgumentException → INVALID
            }
        }
        return null;
    }

    private static Decision invalid() {
        return new Decision(Kind.INVALID, null, ApiErrorCode.AI_RESPONSE_INVALID, null);
    }
}
