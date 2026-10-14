package com.whatif.simulation.domain.simulation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.whatif.simulation.domain.simulation.DispatchState.DONE;
import static com.whatif.simulation.domain.simulation.DispatchState.PENDING;
import static com.whatif.simulation.domain.simulation.DispatchState.POLLING;
import static com.whatif.simulation.domain.simulation.SimulationStatus.QUEUED;
import static com.whatif.simulation.domain.simulation.SimulationStatus.RUNNING;
import static com.whatif.simulation.domain.simulation.SimulationStep.DISPATCH;
import static com.whatif.simulation.domain.simulation.SimulationStep.PREDICT;
import static com.whatif.simulation.domain.simulation.SimulationStep.SAVE_RESULT;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** C4: dispatch_state 값과 Public 상태·ai_job_id 일관성 (DB CHECK와 같은 규칙). */
class DispatchStateTest {

    private static List<SimulationStatus> terminalStatuses() {
        return List.of(SimulationStatus.values()).stream().filter(SimulationStatus::isTerminal).toList();
    }

    @Test
    @DisplayName("dispatch_state는 PENDING/POLLING/DONE 세 값뿐")
    void threeValues() {
        assertEquals(List.of(PENDING, POLLING, DONE), List.of(DispatchState.values()));
    }

    @Test
    @DisplayName("DONE은 모든 terminal 상태와 일치(ai_job_id 유무 무관), 진행 중 상태와는 불일치")
    void doneMatchesTerminalOnly() {
        for (SimulationStatus s : terminalStatuses()) {
            assertTrue(DONE.isConsistentWith(s, true), s + " with job");
            assertTrue(DONE.isConsistentWith(s, false), s + " without job");
        }
        for (SimulationStatus s : List.of(QUEUED, RUNNING)) {
            assertFalse(DONE.isConsistentWith(s, true), s + " with job");
            assertFalse(DONE.isConsistentWith(s, false), s + " without job");
        }
    }

    @Test
    @DisplayName("terminal 상태인데 PENDING/POLLING이면 불일치")
    void terminalRequiresDone() {
        for (SimulationStatus s : terminalStatuses()) {
            assertFalse(PENDING.isConsistentWith(s, false), "PENDING " + s);
            assertFalse(POLLING.isConsistentWith(s, true), "POLLING " + s);
        }
    }

    @Test
    @DisplayName("PENDING은 ai_job_id 없음만 허용 (QUEUED/RUNNING)")
    void pendingHasNoJob() {
        for (SimulationStatus s : List.of(QUEUED, RUNNING)) {
            assertTrue(PENDING.isConsistentWith(s, false), s.name());
            assertFalse(PENDING.isConsistentWith(s, true), s.name());
        }
    }

    @Test
    @DisplayName("POLLING은 ai_job_id 있음만 허용 (QUEUED/RUNNING)")
    void pollingHasJob() {
        for (SimulationStatus s : List.of(QUEUED, RUNNING)) {
            assertTrue(POLLING.isConsistentWith(s, true), s.name());
            assertFalse(POLLING.isConsistentWith(s, false), s.name());
        }
    }

    @Test
    @DisplayName("requireConsistentWith: 불일치면 IllegalArgumentException, status null은 NPE")
    void requireConsistentWith() {
        assertDoesNotThrow(() -> PENDING.requireConsistentWith(QUEUED, false));
        assertThrows(IllegalArgumentException.class, () -> PENDING.requireConsistentWith(QUEUED, true));
        assertThrows(IllegalArgumentException.class, () -> POLLING.requireConsistentWith(SimulationStatus.COMPLETED, true));
        assertThrows(IllegalArgumentException.class, () -> DONE.requireConsistentWith(RUNNING, true));
        assertThrows(NullPointerException.class, () -> DONE.isConsistentWith(null, false));
    }

    @Test
    @DisplayName("대표 흐름: 접수 PENDING → I03 수락 POLLING → 결과 저장 COMPLETED+DONE")
    void typicalFlowStaysConsistent() {
        SimulationState queued = SimulationState.queued(DISPATCH);
        PENDING.requireConsistentWith(queued.status(), false);
        SimulationState running = queued.toRunning(PREDICT, 40);
        POLLING.requireConsistentWith(running.status(), true);
        SimulationState saving = running.toRunning(SAVE_RESULT, 99);
        POLLING.requireConsistentWith(saving.status(), true);
        DONE.requireConsistentWith(saving.toCompleted().status(), true);
    }

    @Test
    @DisplayName("I03 전 실패: QUEUED(PENDING, job 없음) → FAILED+DONE, failedStep DISPATCH")
    void failureBeforeJobIsDoneWithoutJob() {
        SimulationState failed = SimulationState.queued(DISPATCH).toFailed("AI_UNAVAILABLE");
        assertEquals(DISPATCH, failed.failedStep());
        assertTrue(DONE.isConsistentWith(failed.status(), false));
        assertFalse(PENDING.isConsistentWith(failed.status(), false));
    }
}
