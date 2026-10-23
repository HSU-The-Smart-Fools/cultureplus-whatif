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
    @DisplayName("UNSUPPORTED는 종료 결정(Phase 5D 정책), 정의 외 상태·단계 코드는 INVALID")
    void unsupportedAndInvalid() {
        assertEquals(Kind.UNSUPPORTED, AiStatusMapper.decide(QUEUED, true, status("UNSUPPORTED", 0, null, null)).kind());
        assertEquals(Kind.INVALID, AiStatusMapper.decide(QUEUED, true, status("CANCELLED", 0, null, null)).kind());
        assertEquals(Kind.INVALID, AiStatusMapper.decide(QUEUED, true, status(null, 0, null, null)).kind());
        assertEquals(Kind.INVALID, AiStatusMapper.decide(QUEUED, true, null).kind());
        assertEquals(Kind.INVALID, AiStatusMapper.decide(QUEUED, true,
                status("RUNNING", 10, List.of(new Step("TRAIN", "RUNNING")), null)).kind());
    }

    @Test
    @DisplayName("[5D] UNSUPPORTED 원인: 422 계열 공개 코드만 보존, 없음·계약 밖·5xx 코드는 만들지 않음(null). 실패 단계는 AI가 준 FAILED 단계만")
    void unsupportedCauseAndStep() {
        Decision withCause = AiStatusMapper.decide(RUNNING_40, true, status("UNSUPPORTED", 40,
                steps("COMPLETED", "FAILED", "SKIPPED"), Map.of("code", "UNSUPPORTED_MOCK_SCENARIO")));
        assertEquals(Kind.UNSUPPORTED, withCause.kind());
        assertEquals(ApiErrorCode.UNSUPPORTED_MOCK_SCENARIO, withCause.failCode());
        assertEquals(SimulationStep.PREDICT, withCause.failedStep());
        assertNull(withCause.newState());

        for (String code : List.of("UNSUPPORTED_FACILITY", "OUT_OF_SUPPORTED_RANGE", "UNCONFIRMED_ATTRIBUTES", "INVALID_SCENARIO")) {
            assertEquals(ApiErrorCode.valueOf(code), AiStatusMapper.decide(QUEUED, true,
                    status("UNSUPPORTED", 0, null, Map.of("code", code))).failCode(), code);
        }
        for (String code : List.of("UNSUPPORTED_TARGET_WEEK", "AI_UNAVAILABLE", "SIMULATION_FAILED", "unsupported_facility", "")) {
            Decision d = AiStatusMapper.decide(QUEUED, true, status("UNSUPPORTED", 0, null, Map.of("code", code)));
            assertEquals(Kind.UNSUPPORTED, d.kind(), code);
            assertNull(d.failCode(), code);
        }
        Decision noSteps = AiStatusMapper.decide(RUNNING_40, true, status("UNSUPPORTED", 40, null, null));
        assertNull(noSteps.failCode());
        assertNull(noSteps.failedStep(), "no guessed failed step");
        assertEquals(Kind.INVALID, AiStatusMapper.decide(QUEUED, true,
                status("UNSUPPORTED", 0, List.of(new Step("TRAIN", "FAILED")), null)).kind());
    }
}
