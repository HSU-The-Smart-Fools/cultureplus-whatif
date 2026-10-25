package com.whatif.simulation.worker;

import com.whatif.aiclient.dto.AiDtos.JobStatus;
import com.whatif.aiclient.dto.AiDtos.Step;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.simulation.domain.simulation.SimulationState;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.worker.AiStatusMapper.Decision;
import com.whatif.simulation.worker.AiStatusMapper.Kind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class AiStatusMapperTest {

    private static final SimulationState QUEUED = new SimulationState(SimulationStatus.QUEUED, 0, null, null);
    private static final SimulationState RUNNING_40 = new SimulationState(SimulationStatus.RUNNING, 40, SimulationStep.PREDICT, null);

    private static JobStatus status(String s, int progress, List<Step> steps, Map<String, Object> error) {
        return new JobStatus("JOB_1", "SIM_1", s, progress, steps, error);
    }

    private static List<Step> steps(String dispatch, String predict, String save) {
        return List.of(new Step("DISPATCH", dispatch), new Step("PREDICT", predict), new Step("SAVE_RESULT", save));
    }

    @Test
    @DisplayName("ACCEPTED/QUEUED → Public QUEUED 그대로(current_step 미확정 → 변경 없음), RUNNING에서도 되돌리지 않음")
    void acceptedAndQueuedKeep() {
        assertEquals(Kind.KEEP, AiStatusMapper.decide(QUEUED, true, status("ACCEPTED", 0, null, null)).kind());
        assertEquals(Kind.KEEP, AiStatusMapper.decide(QUEUED, true, status("QUEUED", 0, null, null)).kind());
        assertEquals(Kind.KEEP, AiStatusMapper.decide(RUNNING_40, true, status("QUEUED", 0, null, null)).kind());
    }

    @Test
    @DisplayName("RUNNING → RUNNING, 단계는 AI의 RUNNING 단계, progress는 줄지 않고 99를 넘지 않음")
    void running() {
        Decision d = AiStatusMapper.decide(QUEUED, true, status("RUNNING", 40, steps("COMPLETED", "RUNNING", "PENDING"), null));
        assertEquals(Kind.UPDATE, d.kind());
        assertEquals(RUNNING_40, d.newState());

        Decision lower = AiStatusMapper.decide(RUNNING_40, true, status("RUNNING", 10, steps("COMPLETED", "RUNNING", "PENDING"), null));
        assertEquals(Kind.KEEP, lower.kind(), "progress must not go backwards; same state -> no update");

        Decision over = AiStatusMapper.decide(RUNNING_40, true, status("RUNNING", 100, steps("COMPLETED", "RUNNING", "PENDING"), null));
        assertEquals(99, over.newState().progress());
    }

    @Test
    @DisplayName("RUNNING인데 AI가 단계를 알려 주지 않으면 현재 단계 유지(추측하지 않음)")
    void runningWithoutStepKeepsCurrent() {
        Decision fromQueued = AiStatusMapper.decide(QUEUED, true, status("RUNNING", 5, null, null));
        assertNull(fromQueued.newState().currentStep());
        Decision fromRunning = AiStatusMapper.decide(RUNNING_40, true, status("RUNNING", 50, List.of(), null));
        assertEquals(SimulationStep.PREDICT, fromRunning.newState().currentStep());
    }

    @Test
    @DisplayName("COMPLETED/FALLBACK → RUNNING + SAVE_RESULT + progress 99 (Public 완료로 바꾸지 않음)")
    void completedWaitsForResult() {
        for (String s : List.of("COMPLETED", "FALLBACK")) {
            Decision d = AiStatusMapper.decide(RUNNING_40, true, status(s, 100, steps("COMPLETED", "COMPLETED", "COMPLETED"), null));
            assertEquals(Kind.WAIT_FOR_RESULT, d.kind(), s);
            assertEquals(new SimulationState(SimulationStatus.RUNNING, 99, SimulationStep.SAVE_RESULT, null), d.newState(), s);
        }
    }

    @Test
    @DisplayName("FAILED: 계약 코드는 그대로, 아니면 SIMULATION_FAILED. 실패 단계는 AI 단계 > 현재 단계 > ai_job 있으면 PREDICT")
    void failed() {
        Decision known = AiStatusMapper.decide(RUNNING_40, true,
                status("FAILED", 40, steps("COMPLETED", "FAILED", "SKIPPED"), Map.of("code", "AI_UNAVAILABLE")));
        assertEquals(Kind.FAIL, known.kind());
        assertEquals(ApiErrorCode.AI_UNAVAILABLE, known.failCode());
        assertEquals(SimulationStep.PREDICT, known.failedStep());

        Decision unknownCode = AiStatusMapper.decide(RUNNING_40, true, status("FAILED", 40, null, Map.of("code", "MODEL_CRASHED")));
        assertEquals(ApiErrorCode.SIMULATION_FAILED, unknownCode.failCode());
        assertEquals(SimulationStep.PREDICT, unknownCode.failedStep(), "current step");

        Decision noStepQueued = AiStatusMapper.decide(QUEUED, true, status("FAILED", 0, null, null));
        assertEquals(SimulationStep.PREDICT, noStepQueued.failedStep(), "job accepted -> DISPATCH done (examples/23)");
        assertEquals(SimulationStep.DISPATCH, AiStatusMapper.failedStep(QUEUED, false));
    }

    @Test
    @DisplayName("허용 원인이 있는 UNSUPPORTED는 종료 결정, 정의 외 상태·단계 코드는 INVALID")
    void unsupportedAndInvalid() {
        assertEquals(Kind.UNSUPPORTED, AiStatusMapper.decide(QUEUED, true,
                status("UNSUPPORTED", 0, null, Map.of("code", "UNSUPPORTED_FACILITY"))).kind());
        assertEquals(Kind.INVALID, AiStatusMapper.decide(QUEUED, true, status("CANCELLED", 0, null, null)).kind());
        assertEquals(Kind.INVALID, AiStatusMapper.decide(QUEUED, true, status(null, 0, null, null)).kind());
        assertEquals(Kind.INVALID, AiStatusMapper.decide(QUEUED, true, null).kind());
        assertEquals(Kind.INVALID, AiStatusMapper.decide(QUEUED, true,
                status("RUNNING", 10, List.of(new Step("TRAIN", "RUNNING")), null)).kind());
    }

    @Test
    @DisplayName("[O-02] UNSUPPORTED 원인: 허용 목록 4개만 UNSUPPORTED로 보존. 실패 단계는 AI가 준 FAILED 단계, 없으면 PREDICT")
    void unsupportedCauseAndStep() {
        Decision withCause = AiStatusMapper.decide(RUNNING_40, true, status("UNSUPPORTED", 40,
                steps("COMPLETED", "FAILED", "SKIPPED"), Map.of("code", "UNSUPPORTED_MOCK_SCENARIO")));
        assertEquals(Kind.UNSUPPORTED, withCause.kind());
        assertEquals(ApiErrorCode.UNSUPPORTED_MOCK_SCENARIO, withCause.failCode());
        assertEquals(SimulationStep.PREDICT, withCause.failedStep());
        assertNull(withCause.newState());

        Decision aiStep = AiStatusMapper.decide(RUNNING_40, true, status("UNSUPPORTED", 40,
                steps("FAILED", "SKIPPED", "SKIPPED"), Map.of("code", "UNSUPPORTED_FACILITY")));
        assertEquals(SimulationStep.DISPATCH, aiStep.failedStep(), "AI-reported FAILED step wins");

        for (String code : List.of("UNSUPPORTED_FACILITY", "OUT_OF_SUPPORTED_RANGE", "UNSUPPORTED_MOCK_SCENARIO",
                "UNSUPPORTED_TARGET_WEEK")) {
            Decision d = AiStatusMapper.decide(QUEUED, true, status("UNSUPPORTED", 0, null, Map.of("code", code)));
            assertEquals(Kind.UNSUPPORTED, d.kind(), code);
            assertEquals(ApiErrorCode.valueOf(code), d.failCode(), code);
            assertEquals(SimulationStep.PREDICT, d.failedStep(), code + ": no AI step -> PREDICT");
        }
        Decision targetWeek = AiStatusMapper.decide(RUNNING_40, true, status("UNSUPPORTED", 40, null,
                Map.of("code", "UNSUPPORTED_TARGET_WEEK")));
        assertEquals(Kind.UNSUPPORTED, targetWeek.kind());
        assertEquals(ApiErrorCode.UNSUPPORTED_TARGET_WEEK, targetWeek.failCode(), "1.3.1 public cause is preserved");
    }

    @Test
    @DisplayName("[O-02] UNSUPPORTED인데 원인 없음·허용 목록 밖(다른 422 포함) → 코드를 만들지 않고 FAILED + AI_RESPONSE_INVALID, 단계 AI 값·없으면 PREDICT")
    void unsupportedWithoutAllowedCauseFails() {
        for (String code : List.of("INVALID_SCENARIO", "UNCONFIRMED_ATTRIBUTES", "AI_UNAVAILABLE", "SIMULATION_FAILED",
                "unsupported_facility", "NOT_A_CONTRACT_CODE", "")) {
            Decision d = AiStatusMapper.decide(QUEUED, true, status("UNSUPPORTED", 0, null, Map.of("code", code)));
            assertEquals(Kind.FAIL, d.kind(), code);
            assertEquals(ApiErrorCode.AI_RESPONSE_INVALID, d.failCode(), code);
            assertEquals(SimulationStep.PREDICT, d.failedStep(), code);
            assertNull(d.newState(), code);
        }
        Map<String, Object> nullCode = new java.util.HashMap<>();
        nullCode.put("code", null);
        for (Map<String, Object> error : java.util.Arrays.asList(null, Map.<String, Object>of(), nullCode,
                Map.<String, Object>of("code", 422))) {
            Decision d = AiStatusMapper.decide(RUNNING_40, true, status("UNSUPPORTED", 40, null, error));
            assertEquals(Kind.FAIL, d.kind(), String.valueOf(error));
            assertEquals(ApiErrorCode.AI_RESPONSE_INVALID, d.failCode(), String.valueOf(error));
            assertEquals(SimulationStep.PREDICT, d.failedStep(), String.valueOf(error));
        }
        Decision withAiStep = AiStatusMapper.decide(RUNNING_40, true, status("UNSUPPORTED", 40,
                steps("COMPLETED", "COMPLETED", "FAILED"), Map.of("code", "INVALID_SCENARIO")));
        assertEquals(Kind.FAIL, withAiStep.kind());
        assertEquals(SimulationStep.SAVE_RESULT, withAiStep.failedStep(), "AI-reported FAILED step is kept");

        assertEquals(Kind.INVALID, AiStatusMapper.decide(QUEUED, true,
                status("UNSUPPORTED", 0, List.of(new Step("TRAIN", "FAILED")), null)).kind());
    }
}
