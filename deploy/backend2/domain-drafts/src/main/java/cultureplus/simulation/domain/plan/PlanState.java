package cultureplus.simulation.domain.plan;

/**
 * Plan 상태 (CONTRACT v1.3 2·8장: state DRAFT/SEALED).
 */
public enum PlanState {
    /** P04가 원문 세 필드와 설명 속성 후보를 저장한 상태. */
    DRAFT,
    /** P06이 Scenario를 확정한 상태. 이후 변경하지 않는다. */
    SEALED
}
