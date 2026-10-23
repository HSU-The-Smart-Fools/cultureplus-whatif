package com.whatif.simulation.persistence;

import com.whatif.simulation.domain.plan.PlanState;

import java.time.Instant;

/**
 * plan 테이블 한 행 (V202610150136__b2_create_plan.sql).
 *
 * @param planId              plan_id
 * @param version             version. API의 plan_version(항상 1). 낙관적 잠금 컬럼이 아니다
 * @param state               state
 * @param structureInputJson  structure_input_jsonb (object, nullable). P04 원문 세 필드
 * @param attributesJson      attributes_jsonb (array, NOT NULL). P04 없이 SEALED면 "[]"
 * @param dictionaryVersion   dictionary_version (nullable, 원문과 함께 NULL)
 * @param scenarioJson        scenario_jsonb (object, nullable). SEALED만 값이 있다
 * @param createdAt           created_at
 * @param sealedAt            sealed_at (nullable). SEALED만 값이 있다
 */
public record PlanRow(
        String planId,
        int version,
        PlanState state,
        String structureInputJson,
        String attributesJson,
        String dictionaryVersion,
        String scenarioJson,
        Instant createdAt,
        Instant sealedAt) {
}
