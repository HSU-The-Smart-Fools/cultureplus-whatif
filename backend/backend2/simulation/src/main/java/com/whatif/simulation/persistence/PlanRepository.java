package com.whatif.simulation.persistence;

import java.time.Instant;
import java.util.Optional;

/** plan 저장·조회. 트랜잭션은 호출자가 연다. */
public interface PlanRepository {

    /** 새 행 INSERT. plan_id 중복은 DuplicateKeyException, CHECK 위반은 DataIntegrityViolationException. */
    void insert(PlanRow row);

    Optional<PlanRow> findById(String planId);

    /**
     * DRAFT → SEALED 조건부 갱신(state = 'DRAFT'일 때만). 원문·후보·사전 버전은 바꾸지 않는다.
     *
     * @return 갱신했으면 true. 없는 Plan이거나 이미 SEALED면 false(동시 봉인 경쟁에서 진 쪽도 false)
     */
    boolean sealIfDraft(String planId, String scenarioJson, Instant sealedAt);
}
