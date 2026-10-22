package com.whatif.simulation.persistence.jdbc;

import com.whatif.simulation.domain.plan.PlanState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Repository는 트랜잭션을 열지 않고 호출자의 트랜잭션(TransactionTemplate)에 참여한다. */
class JdbcTransactionIT extends JdbcRepositoryTestBase {

    @Test
    @DisplayName("커밋: 한 트랜잭션의 봉인·접수·결과 저장이 함께 보인다")
    void commitTogether() {
        plans.insert(draftPlan("PLN_1"));
        db.tx.executeWithoutResult(status -> {
            assertTrue(plans.sealIfDraft("PLN_1", "{\"facility_id\":\"FAC_DEMO_001\"}", T0.plusSeconds(1)));
            simulations.insert(queuedSimulation("SIM_1", "PLN_1", "IDEM_KEY_0001"));
            results.insert(result("SIM_1"));
        });
        assertEquals(PlanState.SEALED, plans.findById("PLN_1").orElseThrow().state());
        assertTrue(simulations.findById("SIM_1").isPresent());
        assertTrue(results.findBySimulationId("SIM_1").isPresent());
    }

    @Test
    @DisplayName("롤백: 예외가 나면 같은 트랜잭션의 봉인·접수가 모두 취소된다")
    void rollbackOnException() {
        plans.insert(draftPlan("PLN_1"));
        assertThrows(IllegalStateException.class, () -> db.tx.executeWithoutResult(status -> {
            assertTrue(plans.sealIfDraft("PLN_1", "{\"facility_id\":\"FAC_DEMO_001\"}", T0.plusSeconds(1)));
            simulations.insert(queuedSimulation("SIM_1", "PLN_1", "IDEM_KEY_0001"));
            assertTrue(simulations.findById("SIM_1").isPresent(), "visible inside the transaction");
            throw new IllegalStateException("boom");
        }));
        assertEquals(PlanState.DRAFT, plans.findById("PLN_1").orElseThrow().state());
        assertTrue(simulations.findById("SIM_1").isEmpty());
    }

    @Test
    @DisplayName("롤백: 유일성 위반이 나면 앞서 실행한 INSERT도 취소된다(위반을 성공으로 삼키지 않음)")
    void rollbackOnDuplicate() {
        plans.insert(sealedPlanWithoutDraft("PLN_1"));
        simulations.insert(queuedSimulation("SIM_1", "PLN_1", "IDEM_KEY_0001"));

        assertThrows(DuplicateKeyException.class, () -> db.tx.executeWithoutResult(status -> {
            plans.insert(sealedPlanWithoutDraft("PLN_2"));
            simulations.insert(queuedSimulation("SIM_2", "PLN_2", "IDEM_KEY_0001"));   // 같은 Idempotency-Key
        }));
        assertTrue(plans.findById("PLN_2").isEmpty());
        assertEquals(1, db.count("plan"));
        assertEquals(1, db.count("simulation"));
    }

    @Test
    @DisplayName("setRollbackOnly: 예외 없이도 롤백 표시하면 저장하지 않는다")
    void rollbackOnly() {
        db.tx.executeWithoutResult(status -> {
            plans.insert(sealedPlanWithoutDraft("PLN_1"));
            status.setRollbackOnly();
        });
        assertEquals(0, db.count("plan"));
    }
}
