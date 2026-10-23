package com.whatif.simulation.persistence.jdbc;

import com.whatif.common.DataMode;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.SimulationRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcSimulationRepositoryIT extends JdbcRepositoryTestBase {

    @Test
    @DisplayName("QUEUED 저장 후 ID·Plan ID·Idempotency-Key로 같은 행 조회, 전체 컬럼 보존")
    void insertAndFindByAllKeys() {
        plans.insert(sealedPlanWithoutDraft("PLN_1"));
        SimulationRow row = queuedSimulation("SIM_1", "PLN_1", "IDEM_KEY_0001");
        simulations.insert(row);

        SimulationRow byId = simulations.findById("SIM_1").orElseThrow();
        assertRowEquals(row, byId);
        assertRowEquals(row, simulations.findByPlanId("PLN_1").orElseThrow());
        assertRowEquals(row, simulations.findByIdempotencyKey("IDEM_KEY_0001").orElseThrow());

        assertTrue(simulations.findById("SIM_NONE").isEmpty());
        assertTrue(simulations.findByPlanId("PLN_NONE").isEmpty());
        assertTrue(simulations.findByIdempotencyKey("IDEM_KEY_NONE").isEmpty());
    }

    @Test
    @DisplayName("nullable 컬럼: ai_job_id·current_step·failed_step·error_jsonb·lease_until NULL 보존")
    void nullableColumns() {
        plans.insert(sealedPlanWithoutDraft("PLN_1"));
        simulations.insert(queuedSimulation("SIM_1", "PLN_1", "IDEM_KEY_0001"));

        SimulationRow found = simulations.findById("SIM_1").orElseThrow();
        assertNull(found.aiJobId());
        assertNull(found.currentStep());
        assertNull(found.failedStep());
        assertNull(found.errorJson());
        assertNull(found.leaseUntil());
    }

    @Test
    @DisplayName("enum: Public 상태 6개 × dispatch_state·단계·data_mode가 문자열로 저장되고 같은 enum으로 복원")
    void enumMappingForEveryStatus() {
        SimulationRow[] rows = {
                withState(base(1), SimulationStatus.QUEUED, 0, SimulationStep.DISPATCH, null, null, DispatchState.PENDING, null),
                withState(base(2), SimulationStatus.RUNNING, 40, SimulationStep.PREDICT, null, null, DispatchState.POLLING, "JOB_2"),
                withState(base(3), SimulationStatus.COMPLETED, 100, null, null, null, DispatchState.DONE, "JOB_3"),
                withState(base(4), SimulationStatus.FALLBACK, 100, null, null, null, DispatchState.DONE, "JOB_4"),
                withState(base(5), SimulationStatus.UNSUPPORTED, 30, null, null,
                        "{\"code\":\"UNSUPPORTED_FACILITY\"}", DispatchState.DONE, null),
                withState(base(6), SimulationStatus.FAILED, 55, null, SimulationStep.SAVE_RESULT,
                        "{\"code\":\"AI_RESPONSE_INVALID\",\"request_id\":\"REQ_6\"}", DispatchState.DONE, "JOB_6"),
        };
        for (SimulationRow row : rows) {
            plans.insert(sealedPlanWithoutDraft(row.planId()));
            simulations.insert(row);
        }
        for (SimulationRow row : rows) {
            SimulationRow found = simulations.findById(row.simulationId()).orElseThrow();
            assertRowEquals(row, found);
        }
        assertEquals("FAILED|SAVE_RESULT|DONE|REAL", db.jdbc.getJdbcTemplate().queryForObject(
                "SELECT status || '|' || failed_step || '|' || dispatch_state || '|' || data_mode FROM simulation WHERE simulation_id = 'SIM_6'",
                String.class));
    }

    @Test
    @DisplayName("JSONB: 중첩 객체·배열·한글·숫자·null 의미 보존, 텍스트는 PostgreSQL이 정규화")
    void jsonbPreservedSemantically() {
        plans.insert(sealedPlanWithoutDraft("PLN_1"));
        SimulationRow row = withJson(queuedSimulation("SIM_1", "PLN_1", "IDEM_KEY_0001"),
                "{ \"z\" : 1,  \"a\" : {\"b\": [1, 2.5, \"한글\", null, false]}, \"price\": 15000 }");
        simulations.insert(row);

        SimulationRow found = simulations.findById("SIM_1").orElseThrow();
        assertJsonEquals(row.normalizedRequestJson(), found.normalizedRequestJson());
        // jsonb는 원문 텍스트를 보존하지 않는다(키 순서·공백). 바이트 비교가 필요한 값은 이 컬럼에 의존하면 안 된다.
        assertNotEquals(row.normalizedRequestJson(), found.normalizedRequestJson());
        assertEquals("{\"a\": {\"b\": [1, 2.5, \"한글\", null, false]}, \"z\": 1, \"price\": 15000}", found.normalizedRequestJson());
        assertJsonEquals("[\"fallback-v1\"]", found.fallbackModelVersionsJson());
    }

    @Test
    @DisplayName("timestamptz ↔ Instant(µs 절삭, 세션 TimeZone 무관), date ↔ LocalDate")
    void timestampAndDateMapping() {
        plans.insert(sealedPlanWithoutDraft("PLN_1"));
        Instant withNanos = Instant.parse("2026-12-31T15:30:45.123456789Z");
        LocalDate origin = LocalDate.parse("2026-12-31");
        SimulationRow base = queuedSimulation("SIM_1", "PLN_1", "IDEM_KEY_0001");
        SimulationRow row = new SimulationRow(base.simulationId(), base.planId(), base.idempotencyKey(),
                base.publicRequestHash(), base.requestId(), base.normalizedRequestJson(), base.facilitySnapshotJson(),
                base.acceptedResponseJson(), base.aiRequestJson(), base.fallbackModelVersionsJson(), base.aiJobId(),
                base.dataMode(), origin, base.dataSnapshotId(), base.modelVersion(), base.status(), base.progress(),
                base.currentStep(), base.failedStep(), base.errorJson(),
                withNanos, withNanos, withNanos.plusSeconds(600), base.dispatchState(), base.attempts(),
                withNanos, withNanos.plusSeconds(30), base.version());
        simulations.insert(row);

        Instant micros = Instant.parse("2026-12-31T15:30:45.123456Z");
        SimulationRow found = simulations.findById("SIM_1").orElseThrow();
        assertEquals(micros, found.createdAt());
        assertEquals(micros, found.updatedAt());
        assertEquals(micros.plusSeconds(600), found.deadlineAt());
        assertEquals(micros, found.nextAttemptAt());
        assertEquals(micros.plusSeconds(30), found.leaseUntil());
        assertEquals(origin, found.forecastOrigin());

        // 같은 트랜잭션에서 세션 TimeZone을 바꿔도 같은 Instant·LocalDate로 읽힌다.
        SimulationRow inOtherZone = db.tx.execute(status -> {
            db.jdbc.getJdbcTemplate().execute("SET LOCAL TIME ZONE 'Pacific/Kiritimati'");
            return simulations.findById("SIM_1").orElseThrow();
        });
        assertEquals(micros, inOtherZone.createdAt());
        assertEquals(origin, inOtherZone.forecastOrigin());
        assertEquals("2026-12-31 15:30:45.123456+00", db.jdbc.getJdbcTemplate().queryForObject(
                "SELECT to_char(created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS.US') || '+00' FROM simulation",
                String.class));
    }

    @Test
    @DisplayName("version·attempts 값 보존(0이 아닌 값 포함)")
    void versionPreserved() {
        plans.insert(sealedPlanWithoutDraft("PLN_1"));
        SimulationRow base = withState(queuedSimulation("SIM_1", "PLN_1", "IDEM_KEY_0001"),
                SimulationStatus.RUNNING, 20, SimulationStep.PREDICT, null, null, DispatchState.POLLING, "JOB_1");
        SimulationRow row = new SimulationRow(base.simulationId(), base.planId(), base.idempotencyKey(),
                base.publicRequestHash(), base.requestId(), base.normalizedRequestJson(), base.facilitySnapshotJson(),
                base.acceptedResponseJson(), base.aiRequestJson(), base.fallbackModelVersionsJson(), base.aiJobId(),
                base.dataMode(), base.forecastOrigin(), base.dataSnapshotId(), base.modelVersion(), base.status(),
                base.progress(), base.currentStep(), base.failedStep(), base.errorJson(), base.createdAt(),
                base.updatedAt(), base.deadlineAt(), base.dispatchState(), 3, base.nextAttemptAt(),
                T0.plusSeconds(15), 9_000_000_000L);
        simulations.insert(row);

        SimulationRow found = simulations.findById("SIM_1").orElseThrow();
        assertEquals(9_000_000_000L, found.version());
        assertEquals(3, found.attempts());
        assertEquals(T0.plusSeconds(15), found.leaseUntil());
    }

    @Test
    @DisplayName("유일성 위반은 DuplicateKeyException: simulation_id·plan_id·idempotency_key·ai_job_id")
    void uniqueViolations() {
        plans.insert(sealedPlanWithoutDraft("PLN_1"));
        plans.insert(sealedPlanWithoutDraft("PLN_2"));
        simulations.insert(withState(queuedSimulation("SIM_1", "PLN_1", "IDEM_KEY_0001"),
                SimulationStatus.RUNNING, 10, SimulationStep.PREDICT, null, null, DispatchState.POLLING, "JOB_1"));

        assertConstraint(assertThrows(DuplicateKeyException.class,
                () -> simulations.insert(queuedSimulation("SIM_1", "PLN_2", "IDEM_KEY_0002"))), "pk_simulation");
        assertConstraint(assertThrows(DuplicateKeyException.class,
                () -> simulations.insert(queuedSimulation("SIM_2", "PLN_1", "IDEM_KEY_0002"))), "uq_simulation_plan_id");
        assertConstraint(assertThrows(DuplicateKeyException.class,
                () -> simulations.insert(queuedSimulation("SIM_2", "PLN_2", "IDEM_KEY_0001"))), "uq_simulation_idempotency_key");
        assertConstraint(assertThrows(DuplicateKeyException.class,
                () -> simulations.insert(withState(queuedSimulation("SIM_2", "PLN_2", "IDEM_KEY_0002"),
                        SimulationStatus.RUNNING, 10, SimulationStep.PREDICT, null, null, DispatchState.POLLING, "JOB_1"))),
                "uq_simulation_ai_job_id");

        assertEquals(1, db.count("simulation"));
        assertEquals("IDEM_KEY_0001", simulations.findById("SIM_1").orElseThrow().idempotencyKey());
    }

    @Test
    @DisplayName("CHECK·FK 우회 없음: C2 failed_step, C4 dispatch, Idempotency-Key 형식, 없는 Plan")
    void checksAndForeignKeyEnforced() {
        plans.insert(sealedPlanWithoutDraft("PLN_1"));
        SimulationRow q = queuedSimulation("SIM_1", "PLN_1", "IDEM_KEY_0001");

        assertConstraint(assertThrows(DataIntegrityViolationException.class, () -> simulations.insert(
                withState(q, SimulationStatus.FAILED, 50, null, null, "{\"code\":\"X\"}", DispatchState.DONE, null))),
                "ck_simulation_failed_step_required");
        assertConstraint(assertThrows(DataIntegrityViolationException.class, () -> simulations.insert(
                withState(q, SimulationStatus.QUEUED, 0, null, null, null, DispatchState.POLLING, null))),
                "ck_simulation_dispatch_polling_has_job");
        assertConstraint(assertThrows(DataIntegrityViolationException.class, () -> simulations.insert(
                queuedSimulation("SIM_1", "PLN_1", "short"))), "ck_simulation_idempotency_key_format");
        assertConstraint(assertThrows(DataIntegrityViolationException.class, () -> simulations.insert(
                queuedSimulation("SIM_1", "PLN_NONE", "IDEM_KEY_0001"))), "fk_simulation_plan");
        assertEquals(0, db.count("simulation"));
    }

    private static SimulationRow base(int n) {
        return withDataMode(queuedSimulation("SIM_" + n, "PLN_" + n, "IDEM_KEY_000" + n), n % 2 == 0 ? DataMode.REAL : DataMode.MOCK);
    }

    private static SimulationRow withState(SimulationRow r, SimulationStatus status, int progress, SimulationStep currentStep,
                                           SimulationStep failedStep, String errorJson, DispatchState dispatchState,
                                           String aiJobId) {
        return new SimulationRow(r.simulationId(), r.planId(), r.idempotencyKey(), r.publicRequestHash(), r.requestId(),
                r.normalizedRequestJson(), r.facilitySnapshotJson(), r.acceptedResponseJson(), r.aiRequestJson(),
                r.fallbackModelVersionsJson(), aiJobId, r.dataMode(), r.forecastOrigin(), r.dataSnapshotId(),
                r.modelVersion(), status, progress, currentStep, failedStep, errorJson, r.createdAt(),
                r.updatedAt().plusSeconds(5), r.deadlineAt(), dispatchState, r.attempts(), r.nextAttemptAt(),
                r.leaseUntil(), r.version());
    }

    private static SimulationRow withDataMode(SimulationRow r, DataMode dataMode) {
        return new SimulationRow(r.simulationId(), r.planId(), r.idempotencyKey(), r.publicRequestHash(), r.requestId(),
                r.normalizedRequestJson(), r.facilitySnapshotJson(), r.acceptedResponseJson(), r.aiRequestJson(),
                r.fallbackModelVersionsJson(), r.aiJobId(), dataMode, r.forecastOrigin(), r.dataSnapshotId(),
                r.modelVersion(), r.status(), r.progress(), r.currentStep(), r.failedStep(), r.errorJson(), r.createdAt(),
                r.updatedAt(), r.deadlineAt(), r.dispatchState(), r.attempts(), r.nextAttemptAt(), r.leaseUntil(),
                r.version());
    }

    private static SimulationRow withJson(SimulationRow r, String normalizedRequestJson) {
        return new SimulationRow(r.simulationId(), r.planId(), r.idempotencyKey(), r.publicRequestHash(), r.requestId(),
                normalizedRequestJson, r.facilitySnapshotJson(), r.acceptedResponseJson(), r.aiRequestJson(),
                r.fallbackModelVersionsJson(), r.aiJobId(), r.dataMode(), r.forecastOrigin(), r.dataSnapshotId(),
                r.modelVersion(), r.status(), r.progress(), r.currentStep(), r.failedStep(), r.errorJson(), r.createdAt(),
                r.updatedAt(), r.deadlineAt(), r.dispatchState(), r.attempts(), r.nextAttemptAt(), r.leaseUntil(),
                r.version());
    }

    /** JSON 컬럼은 의미 비교, 나머지는 값 비교. */
    private static void assertRowEquals(SimulationRow expected, SimulationRow actual) {
        assertEquals(expected.simulationId(), actual.simulationId());
        assertEquals(expected.planId(), actual.planId());
        assertEquals(expected.idempotencyKey(), actual.idempotencyKey());
        assertEquals(expected.publicRequestHash(), actual.publicRequestHash());
        assertEquals(expected.requestId(), actual.requestId());
        assertJsonEquals(expected.normalizedRequestJson(), actual.normalizedRequestJson());
        assertJsonEquals(expected.facilitySnapshotJson(), actual.facilitySnapshotJson());
        assertJsonEquals(expected.acceptedResponseJson(), actual.acceptedResponseJson());
        assertJsonEquals(expected.aiRequestJson(), actual.aiRequestJson());
        assertJsonEquals(expected.fallbackModelVersionsJson(), actual.fallbackModelVersionsJson());
        assertEquals(expected.aiJobId(), actual.aiJobId());
        assertEquals(expected.dataMode(), actual.dataMode());
        assertEquals(expected.forecastOrigin(), actual.forecastOrigin());
        assertEquals(expected.dataSnapshotId(), actual.dataSnapshotId());
        assertEquals(expected.modelVersion(), actual.modelVersion());
        assertEquals(expected.status(), actual.status());
        assertEquals(expected.progress(), actual.progress());
        assertEquals(expected.currentStep(), actual.currentStep());
        assertEquals(expected.failedStep(), actual.failedStep());
        assertJsonEquals(expected.errorJson(), actual.errorJson());
        assertEquals(expected.createdAt(), actual.createdAt());
        assertEquals(expected.updatedAt(), actual.updatedAt());
        assertEquals(expected.deadlineAt(), actual.deadlineAt());
        assertEquals(expected.dispatchState(), actual.dispatchState());
        assertEquals(expected.attempts(), actual.attempts());
        assertEquals(expected.nextAttemptAt(), actual.nextAttemptAt());
        assertEquals(expected.leaseUntil(), actual.leaseUntil());
        assertEquals(expected.version(), actual.version());
    }
}
