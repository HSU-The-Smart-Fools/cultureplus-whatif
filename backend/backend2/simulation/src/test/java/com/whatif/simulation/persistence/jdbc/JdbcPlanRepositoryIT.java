package com.whatif.simulation.persistence.jdbc;

import com.whatif.simulation.domain.plan.PlanState;
import com.whatif.simulation.persistence.PlanRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcPlanRepositoryIT extends JdbcRepositoryTestBase {

    @Test
    @DisplayName("DRAFT 저장·조회: 모든 컬럼 보존, scenario·sealed_at NULL")
    void insertAndFindDraft() {
        PlanRow draft = draftPlan("PLN_D1");
        plans.insert(draft);

        PlanRow found = plans.findById("PLN_D1").orElseThrow();
        assertEquals("PLN_D1", found.planId());
        assertEquals(1, found.version());
        assertEquals(PlanState.DRAFT, found.state());
        assertJsonEquals(draft.structureInputJson(), found.structureInputJson());
        assertJsonEquals(draft.attributesJson(), found.attributesJson());
        assertEquals("dict-2026-10", found.dictionaryVersion());
        assertNull(found.scenarioJson());
        assertEquals(T0, found.createdAt());
        assertNull(found.sealedAt());
    }

    @Test
    @DisplayName("P04 없이 SEALED 저장·조회: 원문·사전 NULL, 후보 []")
    void insertAndFindSealedWithoutDraft() {
        PlanRow sealed = sealedPlanWithoutDraft("PLN_S1");
        plans.insert(sealed);

        PlanRow found = plans.findById("PLN_S1").orElseThrow();
        assertEquals(PlanState.SEALED, found.state());
        assertNull(found.structureInputJson());
        assertNull(found.dictionaryVersion());
        assertJsonEquals("[]", found.attributesJson());
        assertJsonEquals(sealed.scenarioJson(), found.scenarioJson());
        assertEquals(T0, found.sealedAt());
    }

    @Test
    @DisplayName("없는 ID 조회는 빈 Optional")
    void findMissing() {
        assertTrue(plans.findById("PLN_NONE").isEmpty());
    }

    @Test
    @DisplayName("DRAFT → SEALED 조건부 갱신: 원문·후보·사전 보존, 두 번째 봉인은 false")
    void sealIfDraft() {
        PlanRow draft = draftPlan("PLN_D2");
        plans.insert(draft);
        String scenario = "{\"facility_id\":\"FAC_DEMO_001\",\"confirmed_attributes\":[\"ATTR_OUTDOOR\"]}";

        assertTrue(plans.sealIfDraft("PLN_D2", scenario, T0.plusSeconds(60)));
        PlanRow sealed = plans.findById("PLN_D2").orElseThrow();
        assertEquals(PlanState.SEALED, sealed.state());
        assertJsonEquals(scenario, sealed.scenarioJson());
        assertEquals(T0.plusSeconds(60), sealed.sealedAt());
        assertJsonEquals(draft.structureInputJson(), sealed.structureInputJson());
        assertJsonEquals(draft.attributesJson(), sealed.attributesJson());
        assertEquals(draft.dictionaryVersion(), sealed.dictionaryVersion());

        assertFalse(plans.sealIfDraft("PLN_D2", "{\"other\":true}", T0.plusSeconds(120)), "already sealed");
        PlanRow unchanged = plans.findById("PLN_D2").orElseThrow();
        assertJsonEquals(scenario, unchanged.scenarioJson());
        assertEquals(T0.plusSeconds(60), unchanged.sealedAt());

        assertFalse(plans.sealIfDraft("PLN_NONE", scenario, T0), "missing plan");
    }

    @Test
    @DisplayName("봉인도 CHECK를 지난다: sealed_at < created_at 거절, scenario NULL 거절")
    void sealRespectsChecks() {
        plans.insert(draftPlan("PLN_D3"));
        DataIntegrityViolationException beforeCreated = assertThrows(DataIntegrityViolationException.class,
                () -> plans.sealIfDraft("PLN_D3", "{}", T0.minusSeconds(1)));
        assertConstraint(beforeCreated, "ck_plan_sealed_after_created");

        DataIntegrityViolationException noScenario = assertThrows(DataIntegrityViolationException.class,
                () -> plans.sealIfDraft("PLN_D3", null, T0.plusSeconds(1)));
        assertConstraint(noScenario, "ck_plan_sealed");
        assertEquals(PlanState.DRAFT, plans.findById("PLN_D3").orElseThrow().state());
    }

    @Test
    @DisplayName("plan_id 중복은 DuplicateKeyException(pk_plan), 기존 행 유지")
    void duplicatePlanId() {
        plans.insert(draftPlan("PLN_DUP"));
        DuplicateKeyException e = assertThrows(DuplicateKeyException.class,
                () -> plans.insert(sealedPlanWithoutDraft("PLN_DUP")));
        assertConstraint(e, "pk_plan");
        assertEquals(PlanState.DRAFT, plans.findById("PLN_DUP").orElseThrow().state());
    }

    @Test
    @DisplayName("C5 CHECK 우회 없음: DRAFT에 사전 버전 없음, 원문 없는데 후보 있음")
    void c5ChecksEnforced() {
        PlanRow d = draftPlan("PLN_BAD1");
        PlanRow noDictionary = new PlanRow(d.planId(), 1, PlanState.DRAFT, d.structureInputJson(), d.attributesJson(),
                null, null, T0, null);
        assertConstraint(assertThrows(DataIntegrityViolationException.class, () -> plans.insert(noDictionary)),
                "ck_plan_draft_structure");

        PlanRow s = sealedPlanWithoutDraft("PLN_BAD2");
        PlanRow candidatesWithoutInput = new PlanRow(s.planId(), 1, PlanState.SEALED, null,
                "[{\"attribute_id\":\"ATTR_X\"}]", null, s.scenarioJson(), T0, T0);
        assertConstraint(assertThrows(DataIntegrityViolationException.class, () -> plans.insert(candidatesWithoutInput)),
                "ck_plan_no_structure_empty_attributes");
        assertEquals(0, db.count("plan"));
    }
}
