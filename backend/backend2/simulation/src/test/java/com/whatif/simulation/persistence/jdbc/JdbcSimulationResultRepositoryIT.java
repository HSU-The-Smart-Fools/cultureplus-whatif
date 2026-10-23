package com.whatif.simulation.persistence.jdbc;

import com.whatif.simulation.persistence.SimulationResultRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcSimulationResultRepositoryIT extends JdbcRepositoryTestBase {

    @Test
    @DisplayName("결과 저장·조회: JSONB 두 개 의미 보존, saved_at 보존")
    void insertAndFind() {
        plans.insert(sealedPlanWithoutDraft("PLN_1"));
        simulations.insert(queuedSimulation("SIM_1", "PLN_1", "IDEM_KEY_0001"));
        SimulationResultRow row = result("SIM_1");
        results.insert(row);

        SimulationResultRow found = results.findBySimulationId("SIM_1").orElseThrow();
        assertEquals("SIM_1", found.simulationId());
        assertJsonEquals(row.publicResultJson(), found.publicResultJson());
        assertJsonEquals(row.aiResultJson(), found.aiResultJson());
        assertEquals(row.savedAt(), found.savedAt());
        assertTrue(results.findBySimulationId("SIM_NONE").isEmpty());
    }

    @Test
    @DisplayName("두 번째 결과 저장은 DuplicateKeyException(pk_simulation_result), 첫 결과 유지")
    void secondResultRejected() {
        plans.insert(sealedPlanWithoutDraft("PLN_1"));
        simulations.insert(queuedSimulation("SIM_1", "PLN_1", "IDEM_KEY_0001"));
        results.insert(result("SIM_1"));

        SimulationResultRow second = new SimulationResultRow("SIM_1", "{\"other\":1}", "{\"other\":2}", T0.plusSeconds(99));
        assertConstraint(assertThrows(DuplicateKeyException.class, () -> results.insert(second)), "pk_simulation_result");
        assertJsonEquals(result("SIM_1").publicResultJson(),
                results.findBySimulationId("SIM_1").orElseThrow().publicResultJson());
    }

    @Test
    @DisplayName("없는 Simulation의 결과는 FK 위반, 객체가 아닌 JSON은 CHECK 위반")
    void foreignKeyAndTypeChecks() {
        assertConstraint(assertThrows(DataIntegrityViolationException.class, () -> results.insert(result("SIM_NONE"))),
                "fk_simulation_result_simulation");

        plans.insert(sealedPlanWithoutDraft("PLN_1"));
        simulations.insert(queuedSimulation("SIM_1", "PLN_1", "IDEM_KEY_0001"));
        SimulationResultRow array = new SimulationResultRow("SIM_1", "[1,2]", "{}", T0);
        assertConstraint(assertThrows(DataIntegrityViolationException.class, () -> results.insert(array)),
                "ck_simulation_result_public_type");
        assertEquals(0, db.count("simulation_result"));
    }
}
