package cultureplus.simulation.domain.plan;

import cultureplus.simulation.domain.IllegalStateTransitionException;

import java.time.Instant;
import java.util.Objects;

/**
 * Plan의 상태 전이만 다루는 불변 도메인 객체.
 *
 * <p>계약 근거(CONTRACT v1.3 2장):
 * <ul>
 *   <li>P04가 DRAFT Plan을 만든다. plan_version=1이고 수정 API는 없다.</li>
 *   <li>P06은 DRAFT를 한 번 SEALED로 바꾼다. P04 없이 실행하면 새 SEALED Plan을 만들고 version=1이다.</li>
 * </ul>
 *
 * <p>원문·속성·Scenario 내용, 원문 일치 검사(PLAN_CONTENT_CONFLICT), 동시에 같은 Plan을 소비하는 경쟁은
 * 이 객체가 다루지 않는다. 동시성은 DB(plan_id UNIQUE, 조건부 UPDATE)가 보장해야 한다.
 */
public final class Plan {

    /** 계약상 Plan 수정 API가 없으므로 version은 항상 1. */
    public static final int VERSION = 1;

    private final String planId;
    private final PlanState state;
    private final Instant createdAt;
    private final Instant sealedAt;

    private Plan(String planId, PlanState state, Instant createdAt, Instant sealedAt) {
        if (planId == null || planId.isBlank()) {
            throw new IllegalArgumentException("planId must not be blank");
        }
        this.planId = planId;
        this.state = Objects.requireNonNull(state, "state");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        if ((state == PlanState.SEALED) != (sealedAt != null)) {
            throw new IllegalArgumentException("sealedAt must be set if and only if state is SEALED");
        }
        if (sealedAt != null && sealedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("sealedAt must not be before createdAt");
        }
        this.sealedAt = sealedAt;
    }

    /** P04: 설명 구조화 후 DRAFT Plan 생성. */
    public static Plan draft(String planId, Instant createdAt) {
        return new Plan(planId, PlanState.DRAFT, createdAt, null);
    }

    /** P06을 P04 없이 실행: 처음부터 SEALED인 Plan 생성. */
    public static Plan sealedWithoutDraft(String planId, Instant now) {
        return new Plan(planId, PlanState.SEALED, now, now);
    }

    /** P06: DRAFT → SEALED. SEALED는 다시 봉인하거나 변경할 수 없다. */
    public Plan seal(Instant sealedAt) {
        Objects.requireNonNull(sealedAt, "sealedAt");
        if (state != PlanState.DRAFT) {
            throw new IllegalStateTransitionException(state, PlanState.SEALED, "plan is already sealed");
        }
        return new Plan(planId, PlanState.SEALED, createdAt, sealedAt);
    }

    public String planId() {
        return planId;
    }

    public int version() {
        return VERSION;
    }

    public PlanState state() {
        return state;
    }

    public boolean isSealed() {
        return state == PlanState.SEALED;
    }

    public Instant createdAt() {
        return createdAt;
    }

    /** SEALED가 아니면 null. */
    public Instant sealedAt() {
        return sealedAt;
    }

    @Override
    public String toString() {
        return "Plan[" + planId + ", v" + VERSION + ", " + state + "]";
    }
}
