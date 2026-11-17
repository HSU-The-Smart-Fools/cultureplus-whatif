package com.whatif.simulation.worker;

import com.whatif.aiclient.dto.AiDtos.JobResult;
import com.whatif.common.DataMode;
import com.whatif.simulation.domain.plan.PlanState;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.PlanRow;
import com.whatif.simulation.persistence.SimulationRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import static com.whatif.simulation.worker.AiJsonTest.example;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PublicResultComposerTest {

    private final JsonMapper plain = JsonMapper.builder().build();
    private final AiJson json = new AiJson();
    private final PublicResultComposer composer = new PublicResultComposer();

    @Test
    void officialMetricCannotLeakThroughLegacyPublicContract() throws IOException {
        JsonNode expected = public14Example();
        JobResult result = officialResult();
        assertThrows(PublicResultComposer.InvalidAiResultException.class,
                () -> composer.compose(simulation(expected), plan(expected), result));
    }

    @Test
    void explicitOfficialComposerProducesVersion14WithoutInventingNumbers() throws IOException {
        JsonNode expected = public14Example();
        JobResult result = officialResult();
        var stored = simulation(expected);
        var real = new SimulationRow(result.simulationId(),stored.planId(),stored.idempotencyKey(),stored.publicRequestHash(),
                stored.requestId(),stored.normalizedRequestJson(),stored.facilitySnapshotJson(),stored.acceptedResponseJson(),
                stored.aiRequestJson(),"[]",result.aiJobId(),DataMode.REAL,result.forecastOrigin(),
                (String)result.prediction().get("data_snapshot_id"),(String)result.prediction().get("model_version"),stored.status(),
                stored.progress(),stored.currentStep(),stored.failedStep(),stored.errorJson(),stored.createdAt(),stored.updatedAt(),
                stored.deadlineAt(),stored.dispatchState(),stored.attempts(),stored.nextAttemptAt(),stored.leaseUntil(),stored.version());
        var versioned = plain.readTree(new PublicResultComposer(true).compose(real, plan(expected), result));
        assertEquals("1.4.0", versioned.get("contract_version").asString());
        assertEquals(plain.valueToTree(result.prediction().get("weekly_predictions")),versioned.get("weekly_predictions"));
        assertEquals(plain.valueToTree(result.prediction().get("period_summary")),versioned.get("period_summary"));
    }

    private JsonNode public14Example() throws IOException {
        try(var in=getClass().getResourceAsStream("/public14/result.json")) { return plain.readTree(in); }
    }

    private JobResult officialResult() throws IOException {
        // Share the explicit synthetic BAI fixture; do not relabel MOCK predictions as REAL.
        var resource = java.nio.file.Path.of(System.getProperty("contract.examples"))
                .resolve("../../../backend1/ai-client/src/test/resources/bai11/official-result.json").normalize();
        return json.readJobResult(java.nio.file.Files.readString(resource));
    }

    /** examples/11의 plan.facility·plan.scenario를 접수 때 저장했다고 보고 행을 만든다. 시설 snapshot에는 Facility 외 키도 둔다. */
    private SimulationRow simulation(JsonNode expected) {
        ObjectNode facility = ((ObjectNode) expected.get("plan").get("facility")).deepCopy();
        facility.put("aliases", "[]");
        facility.put("supported", true);
        Instant t = Instant.parse("2026-10-14T03:00:00Z");
        return new SimulationRow("SIM_DEMO_001", "PLN_DEMO_001", "IDEM_KEY_0001", "hash", "REQ_DEMO_001", "{}",
                plain.writeValueAsString(facility), "{}", "{}", "[\"mock_fallback_1.3\"]", "JOB_DEMO_001", DataMode.MOCK,
                LocalDate.parse("2026-10-14"), "mock_20261014_v1", "mock_fixture_1.3", SimulationStatus.RUNNING, 99,
                SimulationStep.SAVE_RESULT, null, null, t, t, t.plusSeconds(180), DispatchState.POLLING, 0, t, t, 3L);
    }

    private PlanRow plan(JsonNode expected) {
        Instant t = Instant.parse("2026-10-14T03:00:00Z");
        return new PlanRow("PLN_DEMO_001", 1, PlanState.SEALED, null, "[]", null,
                plain.writeValueAsString(expected.get("plan").get("scenario")), t, t);
    }

    @Test
    @DisplayName("examples/17(I05) + 접수 정보 → examples/11(P08 SimulationResult)과 완전히 같다")
    void composesExample11() throws IOException {
        JsonNode expected = plain.readTree(example("11_simulation_result_response.json"));
        JobResult result = json.readJobResult(example("17_internal_job_result.json"));

        String composed = composer.compose(simulation(expected), plan(expected), result);
        assertEquals(expected, plain.readTree(composed));
    }

    @Test
    void enabled14DoesNotUpgradeExistingFixtureToReal() throws IOException {
        JsonNode expected=plain.readTree(example("11_simulation_result_response.json"));
        JobResult result=json.readJobResult(example("17_internal_job_result.json"));
        assertEquals(expected,plain.readTree(new PublicResultComposer(true).compose(simulation(expected),plan(expected),result)));
    }

    @Test
    @DisplayName("FALLBACK(examples/26): status·실행 모델·사유는 AI 결과 그대로, 나머지 봉투는 접수 정보")
    void composesFallback() throws IOException {
        JsonNode expected = plain.readTree(example("11_simulation_result_response.json"));
        JobResult result = json.readJobResult(example("26_internal_job_result_fallback.json"));

        JsonNode composed = plain.readTree(composer.compose(simulation(expected), plan(expected), result));
        assertEquals("FALLBACK", composed.get("status").asString());
        assertEquals("mock_fallback_1.3", composed.get("executed_model_version").asString());
        assertEquals("mock_fixture_1.3", composed.get("model_version").asString());
        assertEquals("PRIMARY_MODEL_UNAVAILABLE", composed.get("fallback_reason_code").asString());
        assertEquals(27, composed.size(), "SimulationResult.required has 27 keys");
    }

    @Test
    @DisplayName("prediction 키가 계약과 다르면(누락·추가) AI 응답 오류")
    void rejectsPredictionShapeMismatch() throws IOException {
        JsonNode expected = plain.readTree(example("11_simulation_result_response.json"));
        JobResult ok = json.readJobResult(example("17_internal_job_result.json"));

        Map<String, Object> missing = new HashMap<>(ok.prediction());
        missing.remove("period_summary");
        Map<String, Object> extra = new HashMap<>(ok.prediction());
        extra.put("debug_info", "x");
        for (Map<String, Object> p : new Map[]{missing, extra}) {
            JobResult bad = new JobResult(ok.aiJobId(), ok.simulationId(), ok.status(), ok.dataMode(), ok.forecastOrigin(), p);
            assertThrows(PublicResultComposer.InvalidAiResultException.class,
                    () -> composer.compose(simulation(expected), plan(expected), bad));
        }
        JobResult noPrediction = new JobResult(ok.aiJobId(), ok.simulationId(), ok.status(), ok.dataMode(), ok.forecastOrigin(), null);
        assertThrows(PublicResultComposer.InvalidAiResultException.class,
                () -> composer.compose(simulation(expected), plan(expected), noPrediction));
    }

    @Test
    @DisplayName("저장된 시설 snapshot에 Facility 필수 키가 없거나 plan이 봉인 전이면 B2 데이터 오류(값을 만들지 않음)")
    void rejectsIncompleteStoredSubmission() throws IOException {
        JsonNode expected = plain.readTree(example("11_simulation_result_response.json"));
        JobResult result = json.readJobResult(example("17_internal_job_result.json"));
        SimulationRow full = simulation(expected);
        ObjectNode facility = (ObjectNode) plain.readTree(full.facilitySnapshotJson());
        facility.remove("facility_type");
        SimulationRow noType = new SimulationRow(full.simulationId(), full.planId(), full.idempotencyKey(),
                full.publicRequestHash(), full.requestId(), full.normalizedRequestJson(), plain.writeValueAsString(facility),
                full.acceptedResponseJson(), full.aiRequestJson(), full.fallbackModelVersionsJson(), full.aiJobId(),
                full.dataMode(), full.forecastOrigin(), full.dataSnapshotId(), full.modelVersion(), full.status(),
                full.progress(), full.currentStep(), full.failedStep(), full.errorJson(), full.createdAt(), full.updatedAt(),
                full.deadlineAt(), full.dispatchState(), full.attempts(), full.nextAttemptAt(), full.leaseUntil(), full.version());
        assertThrows(IllegalStateException.class, () -> composer.compose(noType, plan(expected), result));

        PlanRow draft = new PlanRow("PLN_DEMO_001", 1, PlanState.DRAFT, "{}", "[]", "d", null, Instant.now(), null);
        assertThrows(IllegalStateException.class, () -> composer.compose(full, draft, result));
    }
}
