package com.whatif.simulation.persistence.jdbc;

import com.whatif.common.DataMode;
import com.whatif.simulation.domain.plan.PlanState;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.PlanRow;
import com.whatif.simulation.persistence.SimulationResultRow;
import com.whatif.simulation.persistence.SimulationRow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** jdbc-it 공통: 테이블 비우기, 정상 행 생성기, JSON 의미 비교. */
@Tag("jdbc-it")
abstract class JdbcRepositoryTestBase {

    static final Instant T0 = Instant.parse("2026-10-23T01:00:00Z");
    static final LocalDate FORECAST_ORIGIN = LocalDate.parse("2026-10-23");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    JdbcTestDatabase db;
    JdbcPlanRepository plans;
    JdbcSimulationRepository simulations;
    JdbcSimulationResultRepository results;

    @BeforeEach
    void setUpDatabase() {
        db = JdbcTestDatabase.get();
        db.truncateB2Tables();
        plans = new JdbcPlanRepository(db.jdbc);
        simulations = new JdbcSimulationRepository(db.jdbc);
        results = new JdbcSimulationResultRepository(db.jdbc);
    }

    @AfterEach
    void cleanDatabase() {
        db.truncateB2Tables();
    }

    static PlanRow draftPlan(String planId) {
        return new PlanRow(planId, 1, PlanState.DRAFT,
                "{\"title\":\"가을 전시\",\"description\":\"야외 연계 프로그램\",\"category\":\"EXHIBITION\"}",
                "[{\"attribute_id\":\"ATTR_OUTDOOR\",\"status\":\"SUGGESTED\"}]",
                "dict-2026-10", null, T0, null);
    }

    static PlanRow sealedPlanWithoutDraft(String planId) {
        return new PlanRow(planId, 1, PlanState.SEALED, null, "[]", null,
                "{\"facility_id\":\"FAC_DEMO_001\",\"confirmed_attributes\":[]}", T0, T0);
    }

    /** QUEUED·PENDING 접수 직후 행. ai_job_id·current_step·failed_step·error·lease 모두 NULL. */
    static SimulationRow queuedSimulation(String simulationId, String planId, String idempotencyKey) {
        return new SimulationRow(simulationId, planId, idempotencyKey,
                "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08", "REQ_" + simulationId,
                "{\"facility_id\":\"FAC_DEMO_001\",\"start_date\":\"2026-11-01\",\"price\":{\"amount\":15000,\"currency\":\"KRW\"}}",
                "{\"facility_id\":\"FAC_DEMO_001\",\"name\":\"가상 데모 문화전시관\",\"lat\":37.5665,\"lon\":126.978}",
                "{\"simulation_id\":\"" + simulationId + "\",\"status\":\"QUEUED\",\"poll_after_ms\":2000}",
                "{\"scenario\":{\"facility_id\":\"FAC_DEMO_001\"},\"flags\":[true,false,null]}",
                "[\"fallback-v1\"]",
                null, DataMode.MOCK, FORECAST_ORIGIN, "snap-2025", "model-v1",
                SimulationStatus.QUEUED, 0, null, null, null,
                T0, T0, T0.plusSeconds(600),
                DispatchState.PENDING, 0, T0, null, 0L);
    }

    static SimulationResultRow result(String simulationId) {
        return new SimulationResultRow(simulationId,
                "{\"simulation_id\":\"" + simulationId + "\",\"summary\":{\"expected_visitors\":1234,\"ratio\":0.25},\"notes\":[\"한글\",\"x\"]}",
                "{\"job_id\":\"JOB_1\",\"status\":\"COMPLETED\",\"payload\":{\"values\":[1,2,3]}}",
                T0.plusSeconds(30));
    }

    /** 키 순서·공백과 무관한 JSON 의미 비교. */
    static void assertJsonEquals(String expected, String actual) {
        if (expected == null || actual == null) {
            assertEquals(expected, actual);
            return;
        }
        assertEquals(JSON.readTree(expected), JSON.readTree(actual), () -> "JSON differs: " + expected + " vs " + actual);
    }

    /** 제약 위반 메시지에 기대한 제약 이름이 있는지 확인. 접두어가 같은 다른 제약과 구분하려고 따옴표까지 비교한다. */
    static void assertConstraint(DataIntegrityViolationException e, String constraint) {
        String message = String.valueOf(e.getMostSpecificCause().getMessage());
        assertTrue(message.contains("\"" + constraint + "\""),
                () -> "expected constraint " + constraint + " but was: " + message);
    }
}
