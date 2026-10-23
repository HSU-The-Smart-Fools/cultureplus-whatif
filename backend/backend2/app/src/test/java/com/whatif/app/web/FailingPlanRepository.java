package com.whatif.app.web;

import com.whatif.simulation.persistence.PlanRepository;
import com.whatif.simulation.persistence.PlanRow;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Instant;
import java.util.Optional;

/** 테스트 전용: 실제 JDBC PlanRepository에 위임하되, failNextInsert면 INSERT를 DB 오류로 실패시킨다(P04 저장 실패 시험). */
final class FailingPlanRepository implements PlanRepository {

    private final PlanRepository delegate;
    volatile boolean failNextInsert;

    FailingPlanRepository(PlanRepository delegate) {
        this.delegate = delegate;
    }

    @Override
    public void insert(PlanRow row) {
        if (failNextInsert) {
            failNextInsert = false;
            throw new DataAccessResourceFailureException("simulated connection loss during plan insert");
        }
        delegate.insert(row);
    }

    @Override
    public Optional<PlanRow> findById(String planId) {
        return delegate.findById(planId);
    }

    @Override
    public boolean sealIfDraft(String planId, String scenarioJson, Instant sealedAt) {
        return delegate.sealIfDraft(planId, scenarioJson, sealedAt);
    }
}
