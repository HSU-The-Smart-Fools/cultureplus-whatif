package cultureplus.simulation.domain.simulation;

import cultureplus.simulation.domain.IllegalStateTransitionException;
import cultureplus.simulation.domain.testing.MiniTest;
import cultureplus.simulation.domain.testing.MiniTest.Case;

import java.util.List;

import static cultureplus.simulation.domain.simulation.SimulationStatus.COMPLETED;
import static cultureplus.simulation.domain.simulation.SimulationStatus.FAILED;
import static cultureplus.simulation.domain.simulation.SimulationStatus.FALLBACK;
import static cultureplus.simulation.domain.simulation.SimulationStatus.QUEUED;
import static cultureplus.simulation.domain.simulation.SimulationStatus.RUNNING;
import static cultureplus.simulation.domain.simulation.SimulationStatus.UNSUPPORTED;
import static cultureplus.simulation.domain.simulation.SimulationStep.DISPATCH;
import static cultureplus.simulation.domain.simulation.SimulationStep.PREDICT;
import static cultureplus.simulation.domain.simulation.SimulationStep.SAVE_RESULT;
import static cultureplus.simulation.domain.testing.MiniTest.assertEquals;
import static cultureplus.simulation.domain.testing.MiniTest.assertThrows;
import static cultureplus.simulation.domain.testing.MiniTest.assertTrue;
import static cultureplus.simulation.domain.testing.MiniTest.test;

public final class SimulationStateTest {

    private SimulationStateTest() {
    }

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

    public static List<Case> cases() {
        return MiniTest.cases(
            // Enum
            test("상태는 계약의 6개 값뿐", () -> assertEquals(
                    List.of(QUEUED, RUNNING, COMPLETED, FALLBACK, UNSUPPORTED, FAILED),
                    List.of(SimulationStatus.values()))),
            test("단계는 DISPATCH/PREDICT/SAVE_RESULT", () -> assertEquals(
                    List.of(DISPATCH, PREDICT, SAVE_RESULT), List.of(SimulationStep.values()))),
            test("terminal 판별: QUEUED/RUNNING만 비종료", () -> {
                for (SimulationStatus s : SimulationStatus.values()) {
                    assertEquals(s != QUEUED && s != RUNNING, s.isTerminal());
                }
            }),

            // 접수와 진행
            test("접수 직후 QUEUED, progress 0, error 없음", () -> {
                SimulationState s = queued();
                assertEquals(QUEUED, s.status());
                assertEquals(0, s.progress());
                assertEquals(DISPATCH, s.currentStep());
                assertEquals(null, s.errorCode());
            }),
            test("초기 단계 null 허용 (계약 미확정)", () -> assertEquals(null, SimulationState.queued(null).currentStep())),
            test("QUEUED → RUNNING(PREDICT)", () -> {
                SimulationState s = queued().toRunning(PREDICT, 40);
                assertEquals(RUNNING, s.status());
                assertEquals(40, s.progress());
                assertEquals(PREDICT, s.currentStep());
            }),
            test("RUNNING → RUNNING(SAVE_RESULT, 99)", () -> {
                SimulationState s = savingResult();
                assertEquals(RUNNING, s.status());
                assertEquals(SAVE_RESULT, s.currentStep());
                assertEquals(99, s.progress());
            }),
            test("QUEUED 상태 유지하며 진행률 갱신 (advance)", () -> {
                SimulationState s = queued().advance(DISPATCH, 10);
                assertEquals(QUEUED, s.status());
                assertEquals(10, s.progress());
            }),
            test("결과 저장 전 progress 100 거절 (toRunning/advance)", () -> {
                assertThrows(IllegalArgumentException.class, () -> queued().toRunning(SAVE_RESULT, 100));
                assertThrows(IllegalArgumentException.class, () -> queued().advance(DISPATCH, 100));
            }),
            test("progress 범위 밖(-1, 101) 거절", () -> {
                assertThrows(IllegalArgumentException.class, () -> queued().toRunning(PREDICT, -1));
                assertThrows(IllegalArgumentException.class, () -> new SimulationState(RUNNING, 101, PREDICT, null));
                assertThrows(IllegalArgumentException.class, () -> new SimulationState(QUEUED, -1, null, null));
            }),
            test("진행 중 단계 null로 전이 거절", () ->
                assertThrows(NullPointerException.class, () -> queued().toRunning(null, 10))),

            // 완료 계열
            test("RUNNING(SAVE_RESULT) → COMPLETED: progress 100, step null, error null", () -> {
                SimulationState s = savingResult().toCompleted();
                assertEquals(COMPLETED, s.status());
                assertEquals(100, s.progress());
                assertEquals(null, s.currentStep());
                assertEquals(null, s.errorCode());
                assertTrue(s.status().hasResult(), "COMPLETED has result");
            }),
            test("RUNNING(SAVE_RESULT) → FALLBACK: progress 100", () -> {
                SimulationState s = savingResult().toFallback();
                assertEquals(FALLBACK, s.status());
                assertEquals(100, s.progress());
                assertEquals(null, s.currentStep());
            }),
            test("QUEUED에서 바로 COMPLETED/FALLBACK 차단", () -> {
                assertThrows(IllegalStateTransitionException.class, () -> queued().toCompleted());
                assertThrows(IllegalStateTransitionException.class, () -> queued().toFallback());
            }),
            test("RUNNING(PREDICT)에서 COMPLETED 차단 (SAVE_RESULT 거쳐야 함)", () ->
                assertThrows(IllegalStateTransitionException.class, () -> queued().toRunning(PREDICT, 40).toCompleted())),

            // 실패 계열
            test("QUEUED → FAILED: 마지막 progress 유지, step null, 원인 보존", () -> {
                SimulationState s = queued().advance(DISPATCH, 20).toFailed("AI_UNAVAILABLE");
                assertEquals(FAILED, s.status());
                assertEquals(20, s.progress());
                assertEquals(null, s.currentStep());
                assertEquals("AI_UNAVAILABLE", s.errorCode());
            }),
            test("RUNNING(SAVE_RESULT, 99) → FAILED: progress 99 유지", () -> {
                SimulationState s = savingResult().toFailed("AI_TIMEOUT");
                assertEquals(99, s.progress());
                assertEquals(null, s.currentStep());
            }),
            test("RUNNING → UNSUPPORTED: progress 유지, step null", () -> {
                SimulationState s = queued().toRunning(PREDICT, 40).toUnsupported("UNSUPPORTED_TARGET_WEEK");
                assertEquals(UNSUPPORTED, s.status());
                assertEquals(40, s.progress());
                assertEquals(null, s.currentStep());
                assertEquals("UNSUPPORTED_TARGET_WEEK", s.errorCode());
            }),
            test("UNSUPPORTED는 error 없이도 허용 (계약 미확정)", () ->
                assertEquals(null, queued().toUnsupported(null).errorCode())),
            test("FAILED는 원인 코드 필수 (null/공백 거절)", () -> {
                assertThrows(IllegalArgumentException.class, () -> queued().toFailed(null));
                assertThrows(IllegalArgumentException.class, () -> queued().toFailed(" "));
                assertThrows(IllegalArgumentException.class, () -> new SimulationState(FAILED, 40, null, null));
            }),

            // terminal 보호
            test("모든 terminal 상태에서 모든 전이 차단", () -> {
                for (SimulationState t : terminalStates()) {
                    assertThrows(IllegalStateTransitionException.class, () -> t.toRunning(PREDICT, 50));
                    assertThrows(IllegalStateTransitionException.class, () -> t.advance(PREDICT, 50));
                    assertThrows(IllegalStateTransitionException.class, t::toCompleted);
                    assertThrows(IllegalStateTransitionException.class, t::toFallback);
                    assertThrows(IllegalStateTransitionException.class, () -> t.toFailed("AI_TIMEOUT"));
                    assertThrows(IllegalStateTransitionException.class, () -> t.toUnsupported(null));
                }
            }),
            test("FAILED 뒤 늦은 완료 결과로 COMPLETED 전환 차단", () -> {
                SimulationState failed = savingResult().toFailed("AI_TIMEOUT");
                IllegalStateTransitionException e =
                        assertThrows(IllegalStateTransitionException.class, failed::toCompleted);
                assertEquals("FAILED", e.from());
            }),
            test("전이는 원래 객체를 바꾸지 않음 (불변)", () -> {
                SimulationState running = savingResult();
                running.toCompleted();
                assertEquals(RUNNING, running.status());
                assertEquals(99, running.progress());
            }),

            // 값 조합 불변식 (DB CHECK와 같은 규칙)
            test("완료 계열인데 progress 99 거절", () ->
                assertThrows(IllegalArgumentException.class, () -> new SimulationState(COMPLETED, 99, null, null))),
            test("비완료 상태인데 progress 100 거절", () -> {
                for (SimulationStatus s : List.of(QUEUED, RUNNING, UNSUPPORTED, FAILED)) {
                    assertThrows(IllegalArgumentException.class, () -> new SimulationState(s, 100, null, "E"));
                }
            }),
            test("terminal인데 current_step 존재 거절", () -> {
                assertThrows(IllegalArgumentException.class, () -> new SimulationState(FAILED, 40, PREDICT, "AI_TIMEOUT"));
                assertThrows(IllegalArgumentException.class, () -> new SimulationState(COMPLETED, 100, SAVE_RESULT, null));
            }),
            test("완료 계열인데 error 존재 거절", () ->
                assertThrows(IllegalArgumentException.class, () -> new SimulationState(FALLBACK, 100, null, "E"))),
            test("terminal 상태 모두 current_step=null", () -> {
                for (SimulationState t : terminalStates()) {
                    assertEquals(null, t.currentStep());
                }
            })
        );
    }
}
