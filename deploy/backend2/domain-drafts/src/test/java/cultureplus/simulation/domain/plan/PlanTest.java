package cultureplus.simulation.domain.plan;

import cultureplus.simulation.domain.IllegalStateTransitionException;
import cultureplus.simulation.domain.testing.MiniTest;
import cultureplus.simulation.domain.testing.MiniTest.Case;

import java.time.Instant;
import java.util.List;

import static cultureplus.simulation.domain.testing.MiniTest.assertEquals;
import static cultureplus.simulation.domain.testing.MiniTest.assertThrows;
import static cultureplus.simulation.domain.testing.MiniTest.assertTrue;
import static cultureplus.simulation.domain.testing.MiniTest.test;

public final class PlanTest {

    private static final Instant T0 = Instant.parse("2026-10-14T03:00:00Z");
    private static final Instant T1 = T0.plusSeconds(60);

    private PlanTest() {
    }

    public static List<Case> cases() {
        return MiniTest.cases(
            test("P04: DRAFT 생성 (version=1, sealedAt 없음)", () -> {
                Plan plan = Plan.draft("PLN_1", T0);
                assertEquals(PlanState.DRAFT, plan.state());
                assertEquals(1, plan.version());
                assertEquals(null, plan.sealedAt());
                assertTrue(!plan.isSealed(), "draft must not be sealed");
            }),
            test("P06: DRAFT → SEALED", () -> {
                Plan sealed = Plan.draft("PLN_1", T0).seal(T1);
                assertEquals(PlanState.SEALED, sealed.state());
                assertEquals(T1, sealed.sealedAt());
                assertEquals(T0, sealed.createdAt());
                assertEquals(1, sealed.version());
            }),
            test("seal은 원래 DRAFT 객체를 바꾸지 않음 (불변)", () -> {
                Plan draft = Plan.draft("PLN_1", T0);
                draft.seal(T1);
                assertEquals(PlanState.DRAFT, draft.state());
            }),
            test("P04 없이 P06: 처음부터 SEALED, version=1", () -> {
                Plan plan = Plan.sealedWithoutDraft("PLN_2", T0);
                assertEquals(PlanState.SEALED, plan.state());
                assertEquals(1, plan.version());
                assertEquals(T0, plan.sealedAt());
            }),
            test("SEALED 재봉인 차단", () -> {
                Plan sealed = Plan.draft("PLN_1", T0).seal(T1);
                IllegalStateTransitionException e =
                        assertThrows(IllegalStateTransitionException.class, () -> sealed.seal(T1.plusSeconds(1)));
                assertEquals("SEALED", e.from());
            }),
            test("P04 없이 만든 SEALED도 재봉인 차단", () -> {
                Plan plan = Plan.sealedWithoutDraft("PLN_2", T0);
                assertThrows(IllegalStateTransitionException.class, () -> plan.seal(T1));
            }),
            test("생성 시각보다 이른 봉인 시각 거절", () -> {
                Plan draft = Plan.draft("PLN_1", T1);
                assertThrows(IllegalArgumentException.class, () -> draft.seal(T0));
            }),
            test("빈 planId 거절", () -> {
                assertThrows(IllegalArgumentException.class, () -> Plan.draft(" ", T0));
                assertThrows(IllegalArgumentException.class, () -> Plan.sealedWithoutDraft(null, T0));
            }),
            test("null 시각 거절", () -> {
                assertThrows(NullPointerException.class, () -> Plan.draft("PLN_1", null));
                assertThrows(NullPointerException.class, () -> Plan.draft("PLN_1", T0).seal(null));
            }),
            test("PlanState는 DRAFT/SEALED 두 값뿐", () ->
                assertEquals(List.of(PlanState.DRAFT, PlanState.SEALED), List.of(PlanState.values())))
        );
    }
}
