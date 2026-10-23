package com.whatif.simulation.domain.plan;

import com.whatif.simulation.domain.IllegalStateTransitionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PlanTest {

    private static final Instant T0 = Instant.parse("2026-10-14T03:00:00Z");
    private static final Instant T1 = T0.plusSeconds(60);

    @Test
    @DisplayName("P04: DRAFT 생성 (version=1, sealedAt 없음)")
    void draftCreated() {
        Plan plan = Plan.draft("PLN_1", T0);
        assertEquals(PlanState.DRAFT, plan.state());
        assertEquals(1, plan.version());
        assertNull(plan.sealedAt());
        assertFalse(plan.isSealed(), "draft must not be sealed");
    }

    @Test
    @DisplayName("P06: DRAFT → SEALED")
    void draftToSealed() {
        Plan sealed = Plan.draft("PLN_1", T0).seal(T1);
        assertEquals(PlanState.SEALED, sealed.state());
        assertEquals(T1, sealed.sealedAt());
        assertEquals(T0, sealed.createdAt());
        assertEquals(1, sealed.version());
    }

    @Test
    @DisplayName("seal은 원래 DRAFT 객체를 바꾸지 않음 (불변)")
    void sealDoesNotMutateDraft() {
        Plan draft = Plan.draft("PLN_1", T0);
        draft.seal(T1);
        assertEquals(PlanState.DRAFT, draft.state());
    }

    @Test
    @DisplayName("P04 없이 P06: 처음부터 SEALED, version=1")
    void sealedWithoutDraft() {
        Plan plan = Plan.sealedWithoutDraft("PLN_2", T0);
        assertEquals(PlanState.SEALED, plan.state());
        assertEquals(1, plan.version());
        assertEquals(T0, plan.sealedAt());
    }

    @Test
    @DisplayName("SEALED 재봉인 차단")
    void resealBlocked() {
        Plan sealed = Plan.draft("PLN_1", T0).seal(T1);
        IllegalStateTransitionException e =
                assertThrows(IllegalStateTransitionException.class, () -> sealed.seal(T1.plusSeconds(1)));
        assertEquals("SEALED", e.from());
    }

    @Test
    @DisplayName("P04 없이 만든 SEALED도 재봉인 차단")
    void resealOfSealedWithoutDraftBlocked() {
        Plan plan = Plan.sealedWithoutDraft("PLN_2", T0);
        assertThrows(IllegalStateTransitionException.class, () -> plan.seal(T1));
    }

    @Test
    @DisplayName("생성 시각보다 이른 봉인 시각 거절")
    void sealBeforeCreatedRejected() {
        Plan draft = Plan.draft("PLN_1", T1);
        assertThrows(IllegalArgumentException.class, () -> draft.seal(T0));
    }

    @Test
    @DisplayName("빈 planId 거절")
    void blankPlanIdRejected() {
        assertThrows(IllegalArgumentException.class, () -> Plan.draft(" ", T0));
        assertThrows(IllegalArgumentException.class, () -> Plan.sealedWithoutDraft(null, T0));
    }

    @Test
    @DisplayName("null 시각 거절")
    void nullTimeRejected() {
        assertThrows(NullPointerException.class, () -> Plan.draft("PLN_1", null));
        assertThrows(NullPointerException.class, () -> Plan.draft("PLN_1", T0).seal(null));
    }

    @Test
    @DisplayName("PlanState는 DRAFT/SEALED 두 값뿐")
    void planStateValues() {
        assertEquals(List.of(PlanState.DRAFT, PlanState.SEALED), List.of(PlanState.values()));
    }
}
