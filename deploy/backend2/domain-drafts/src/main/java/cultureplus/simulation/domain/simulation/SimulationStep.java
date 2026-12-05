package cultureplus.simulation.domain.simulation;

/**
 * 진행 단계 (openapi v1.3 Step.code / SimulationStatus.current_step).
 */
public enum SimulationStep {
    DISPATCH,
    PREDICT,
    SAVE_RESULT
}
