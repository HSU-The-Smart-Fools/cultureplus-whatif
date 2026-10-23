package com.whatif.simulation.domain.simulation;

import com.whatif.simulation.domain.IllegalStateTransitionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.whatif.simulation.domain.simulation.SimulationStatus.COMPLETED;
import static com.whatif.simulation.domain.simulation.SimulationStatus.FAILED;
import static com.whatif.simulation.domain.simulation.SimulationStatus.FALLBACK;
import static com.whatif.simulation.domain.simulation.SimulationStatus.QUEUED;
import static com.whatif.simulation.domain.simulation.SimulationStatus.RUNNING;
import static com.whatif.simulation.domain.simulation.SimulationStatus.UNSUPPORTED;
import static com.whatif.simulation.domain.simulation.SimulationStep.DISPATCH;
import static com.whatif.simulation.domain.simulation.SimulationStep.PREDICT;
import static com.whatif.simulation.domain.simulation.SimulationStep.SAVE_RESULT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimulationStateTest {

    private static SimulationState queued() {
        return SimulationState.queued(DISPATCH);
    }

    private static SimulationState savingResult() {
        return queued().toRunning(PREDICT, 40).toRunning(SAVE_RESULT, 99);
    }

    private static List<SimulationState> terminalStates() {
        return List.of(
                savingResult().toCompleted(),
                savingResult().toFallback(),
                queued().toFailed("AI_TIMEOUT"),
                queued().toUnsupported("UNSUPPORTED_TARGET_WEEK"));
    }

    // Enum

    @Test
    @DisplayName("상태는 계약의 6개 값뿐")
    void sixStatuses() {
        assertEquals(List.of(QUEUED, RUNNING, COMPLETED, FALLBACK, UNSUPPORTED, FAILED),
                List.of(SimulationStatus.values()));
    }

    @Test
    @DisplayName("단계는 DISPATCH/PREDICT/SAVE_RESULT")
    void threeSteps() {
        assertEquals(List.of(DISPATCH, PREDICT, SAVE_RESULT), List.of(SimulationStep.values()));
    }

    @Test
    @DisplayName("terminal 판별: QUEUED/RUNNING만 비종료")
    void terminalStatuses() {
        for (SimulationStatus s : SimulationStatus.values()) {
            assertEquals(s != QUEUED && s != RUNNING, s.isTerminal());
        }
    }

    // 접수와 진행

    @Test
    @DisplayName("접수 직후 QUEUED, progress 0, error 없음")
    void queuedInitialState() {
        SimulationState s = queued();
        assertEquals(QUEUED, s.status());
        assertEquals(0, s.progress());
        assertEquals(DISPATCH, s.currentStep());
        assertNull(s.errorCode());
    }

    @Test
    @DisplayName("초기 단계 null 허용 (계약 미확정)")
    void queuedWithNullStep() {
        assertNull(SimulationState.queued(null).currentStep());
    }

    @Test
    @DisplayName("QUEUED → RUNNING(PREDICT)")
    void queuedToRunning() {
        SimulationState s = queued().toRunning(PREDICT, 40);
        assertEquals(RUNNING, s.status());
        assertEquals(40, s.progress());
        assertEquals(PREDICT, s.currentStep());
    }

    @Test
    @DisplayName("RUNNING → RUNNING(SAVE_RESULT, 99)")
    void runningToSaveResult() {
        SimulationState s = savingResult();
        assertEquals(RUNNING, s.status());
        assertEquals(SAVE_RESULT, s.currentStep());
        assertEquals(99, s.progress());
    }

    @Test
    @DisplayName("QUEUED 상태 유지하며 진행률 갱신 (advance)")
    void advanceKeepsQueued() {
        SimulationState s = queued().advance(DISPATCH, 10);
        assertEquals(QUEUED, s.status());
        assertEquals(10, s.progress());
    }

    @Test
    @DisplayName("결과 저장 전 progress 100 거절 (toRunning/advance)")
    void progress100BeforeSaveRejected() {
        assertThrows(IllegalArgumentException.class, () -> queued().toRunning(SAVE_RESULT, 100));
        assertThrows(IllegalArgumentException.class, () -> queued().advance(DISPATCH, 100));
    }

    @Test
    @DisplayName("progress 범위 밖(-1, 101) 거절")
    void progressOutOfRangeRejected() {
        assertThrows(IllegalArgumentException.class, () -> queued().toRunning(PREDICT, -1));
        assertThrows(IllegalArgumentException.class, () -> new SimulationState(RUNNING, 101, PREDICT, null));
        assertThrows(IllegalArgumentException.class, () -> new SimulationState(QUEUED, -1, null, null));
    }

    @Test
    @DisplayName("진행 중 단계 null로 전이 거절")
    void nullStepTransitionRejected() {
        assertThrows(NullPointerException.class, () -> queued().toRunning(null, 10));
    }

    // 완료 계열

    @Test
    @DisplayName("RUNNING(SAVE_RESULT) → COMPLETED: progress 100, step null, error null")
    void saveResultToCompleted() {
        SimulationState s = savingResult().toCompleted();
        assertEquals(COMPLETED, s.status());
        assertEquals(100, s.progress());
        assertNull(s.currentStep());
        assertNull(s.errorCode());
        assertTrue(s.status().hasResult(), "COMPLETED has result");
    }

    @Test
    @DisplayName("RUNNING(SAVE_RESULT) → FALLBACK: progress 100")
    void saveResultToFallback() {
        SimulationState s = savingResult().toFallback();
        assertEquals(FALLBACK, s.status());
        assertEquals(100, s.progress());
        assertNull(s.currentStep());
    }

    @Test
    @DisplayName("QUEUED에서 바로 COMPLETED/FALLBACK 차단")
    void queuedToResultBlocked() {
        assertThrows(IllegalStateTransitionException.class, () -> queued().toCompleted());
        assertThrows(IllegalStateTransitionException.class, () -> queued().toFallback());
    }

    @Test
    @DisplayName("RUNNING(PREDICT)에서 COMPLETED 차단 (SAVE_RESULT 거쳐야 함)")
    void predictToCompletedBlocked() {
        assertThrows(IllegalStateTransitionException.class, () -> queued().toRunning(PREDICT, 40).toCompleted());
    }

    // 실패 계열

    @Test
    @DisplayName("QUEUED → FAILED: 마지막 progress 유지, step null, 원인 보존")
    void queuedToFailed() {
        SimulationState s = queued().advance(DISPATCH, 20).toFailed("AI_UNAVAILABLE");
        assertEquals(FAILED, s.status());
        assertEquals(20, s.progress());
        assertNull(s.currentStep());
        assertEquals("AI_UNAVAILABLE", s.errorCode());
    }

    @Test
    @DisplayName("RUNNING(SAVE_RESULT, 99) → FAILED: progress 99 유지")
    void saveResultToFailed() {
        SimulationState s = savingResult().toFailed("AI_TIMEOUT");
        assertEquals(99, s.progress());
        assertNull(s.currentStep());
    }

    @Test
    @DisplayName("RUNNING → UNSUPPORTED: progress 유지, step null")
    void runningToUnsupported() {
        SimulationState s = queued().toRunning(PREDICT, 40).toUnsupported("UNSUPPORTED_TARGET_WEEK");
        assertEquals(UNSUPPORTED, s.status());
        assertEquals(40, s.progress());
        assertNull(s.currentStep());
        assertEquals("UNSUPPORTED_TARGET_WEEK", s.errorCode());
    }

    @Test
    @DisplayName("UNSUPPORTED는 error 없이도 허용 (계약 미확정)")
    void unsupportedWithoutError() {
        assertNull(queued().toUnsupported(null).errorCode());
    }

    @Test
    @DisplayName("FAILED는 원인 코드 필수 (null/공백 거절)")
    void failedRequiresErrorCode() {
        assertThrows(IllegalArgumentException.class, () -> queued().toFailed(null));
        assertThrows(IllegalArgumentException.class, () -> queued().toFailed(" "));
        assertThrows(IllegalArgumentException.class, () -> new SimulationState(FAILED, 40, null, null));
    }

    // terminal 보호

    @Test
    @DisplayName("모든 terminal 상태에서 모든 전이 차단")
    void terminalBlocksAllTransitions() {
        for (SimulationState t : terminalStates()) {
            assertThrows(IllegalStateTransitionException.class, () -> t.toRunning(PREDICT, 50));
            assertThrows(IllegalStateTransitionException.class, () -> t.advance(PREDICT, 50));
            assertThrows(IllegalStateTransitionException.class, t::toCompleted);
            assertThrows(IllegalStateTransitionException.class, t::toFallback);
            assertThrows(IllegalStateTransitionException.class, () -> t.toFailed("AI_TIMEOUT"));
            assertThrows(IllegalStateTransitionException.class, () -> t.toUnsupported(null));
        }
    }

    @Test
    @DisplayName("FAILED 뒤 늦은 완료 결과로 COMPLETED 전환 차단")
    void lateCompletionAfterFailedBlocked() {
        SimulationState failed = savingResult().toFailed("AI_TIMEOUT");
        IllegalStateTransitionException e =
                assertThrows(IllegalStateTransitionException.class, failed::toCompleted);
        assertEquals("FAILED", e.from());
    }

    @Test
    @DisplayName("전이는 원래 객체를 바꾸지 않음 (불변)")
    void transitionDoesNotMutate() {
        SimulationState running = savingResult();
        running.toCompleted();
        assertEquals(RUNNING, running.status());
        assertEquals(99, running.progress());
    }

    // 값 조합 불변식 (DB CHECK와 같은 규칙)

    @Test
    @DisplayName("완료 계열인데 progress 99 거절")
    void completedWith99Rejected() {
        assertThrows(IllegalArgumentException.class, () -> new SimulationState(COMPLETED, 99, null, null));
    }

    @Test
    @DisplayName("비완료 상태인데 progress 100 거절")
    void nonCompletedWith100Rejected() {
        for (SimulationStatus s : List.of(QUEUED, RUNNING, UNSUPPORTED, FAILED)) {
            assertThrows(IllegalArgumentException.class, () -> new SimulationState(s, 100, null, "E"));
        }
    }

    @Test
    @DisplayName("terminal인데 current_step 존재 거절")
    void terminalWithStepRejected() {
        assertThrows(IllegalArgumentException.class, () -> new SimulationState(FAILED, 40, PREDICT, "AI_TIMEOUT"));
        assertThrows(IllegalArgumentException.class, () -> new SimulationState(COMPLETED, 100, SAVE_RESULT, null));
    }

    @Test
    @DisplayName("완료 계열인데 error 존재 거절")
    void completedWithErrorRejected() {
        assertThrows(IllegalArgumentException.class, () -> new SimulationState(FALLBACK, 100, null, "E"));
    }

    @Test
    @DisplayName("terminal 상태 모두 current_step=null")
    void terminalStepsAreNull() {
        for (SimulationState t : terminalStates()) {
            assertNull(t.currentStep());
        }
    }

    // 실패 단계 (C2: FAILED 필수, QUEUED/RUNNING/COMPLETED/FALLBACK 금지, UNSUPPORTED 미확정)

    @Test
    @DisplayName("C2: FAILED는 실패 시점의 현재 단계를 failedStep으로 보존")
    void failedKeepsCurrentStepAsFailedStep() {
        assertEquals(DISPATCH, queued().toFailed("AI_UNAVAILABLE").failedStep());
        assertEquals(PREDICT, queued().toRunning(PREDICT, 40).toFailed("AI_TIMEOUT").failedStep());
        assertEquals(SAVE_RESULT, savingResult().toFailed("AI_TIMEOUT").failedStep());
    }

    @Test
    @DisplayName("C2: 실패 단계 명시 (toFailed(code, step)), null 거절")
    void failedWithExplicitStep() {
        SimulationState s = queued().toRunning(SAVE_RESULT, 99).toFailed("AI_TIMEOUT", PREDICT);
        assertEquals(FAILED, s.status());
        assertEquals(PREDICT, s.failedStep());
        assertEquals(99, s.progress());
        assertThrows(NullPointerException.class, () -> queued().toFailed("AI_TIMEOUT", null));
    }

    @Test
    @DisplayName("C2: 현재 단계가 null이면 실패 단계를 추정하지 않음 (QUEUED 초기 단계 미확정)")
    void failedFromNullStepNeedsExplicitStep() {
        assertThrows(IllegalArgumentException.class, () -> SimulationState.queued(null).toFailed("AI_UNAVAILABLE"));
        assertEquals(DISPATCH, SimulationState.queued(null).toFailed("AI_UNAVAILABLE", DISPATCH).failedStep());
    }

    @Test
    @DisplayName("C2: FAILED인데 failedStep 없음 거절")
    void failedWithoutFailedStepRejected() {
        assertThrows(IllegalArgumentException.class, () -> new SimulationState(FAILED, 40, null, "AI_TIMEOUT", null));
        assertThrows(IllegalArgumentException.class, () -> new SimulationState(FAILED, 40, null, "AI_TIMEOUT"));
    }

    @Test
    @DisplayName("C2: QUEUED/RUNNING/COMPLETED/FALLBACK에 failedStep 거절")
    void failedStepForbiddenOutsideFailed() {
        assertThrows(IllegalArgumentException.class, () -> new SimulationState(QUEUED, 0, DISPATCH, null, DISPATCH));
        assertThrows(IllegalArgumentException.class, () -> new SimulationState(RUNNING, 40, PREDICT, null, PREDICT));
        assertThrows(IllegalArgumentException.class, () -> new SimulationState(COMPLETED, 100, null, null, PREDICT));
        assertThrows(IllegalArgumentException.class, () -> new SimulationState(FALLBACK, 100, null, null, SAVE_RESULT));
    }

    @Test
    @DisplayName("C2: 실패가 아닌 전이 결과에는 failedStep 없음")
    void nonFailedTransitionsHaveNoFailedStep() {
        assertNull(queued().failedStep());
        assertNull(queued().advance(DISPATCH, 10).failedStep());
        assertNull(savingResult().failedStep());
        assertNull(savingResult().toCompleted().failedStep());
        assertNull(savingResult().toFallback().failedStep());
    }

    @Test
    @DisplayName("C2: UNSUPPORTED의 failedStep은 제한하지 않음 (계약 미확정), toUnsupported는 기록하지 않음")
    void unsupportedFailedStepNotRestricted() {
        assertNull(queued().toRunning(PREDICT, 40).toUnsupported("UNSUPPORTED_TARGET_WEEK").failedStep());
        assertNull(new SimulationState(UNSUPPORTED, 40, null, null, null).failedStep());
        assertEquals(PREDICT, new SimulationState(UNSUPPORTED, 40, null, null, PREDICT).failedStep());
    }

    @Test
    @DisplayName("4개 인자 생성자 = failedStep null")
    void fourArgConstructorMeansNoFailedStep() {
        assertEquals(new SimulationState(RUNNING, 40, PREDICT, null, null), new SimulationState(RUNNING, 40, PREDICT, null));
    }
}
