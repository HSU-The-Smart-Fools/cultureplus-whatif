package cultureplus.simulation.domain.simulation;

/**
 * Public Simulation 상태 (openapi v1.3 SimulationStatus.status).
 * CONTRACT 5장: 6개 상태 외 CANCELLED/SAVING 등 별도 상태는 추가하지 않는다.
 */
public enum SimulationStatus {
    QUEUED,
    RUNNING,
    COMPLETED,
    FALLBACK,
    UNSUPPORTED,
    FAILED;

    /** 종료 상태는 덮어쓰지 않는다. */
    public boolean isTerminal() {
        return this != QUEUED && this != RUNNING;
    }

    /** 저장된 결과가 있어야 하는 완료 계열 (P08 200). */
    public boolean hasResult() {
        return this == COMPLETED || this == FALLBACK;
    }
}
