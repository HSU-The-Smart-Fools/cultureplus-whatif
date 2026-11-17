package com.whatif.aiclient;

import com.whatif.aiclient.api.ExpectedRun;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.aiclient.model.OfficialFacilityMapping.Support;
import com.whatif.common.DataMode;
import com.whatif.scenario.model.NormalizedScenario;
import com.whatif.scenario.model.ScenarioInput;
import com.whatif.scenario.stub.BasicScenarioValidator;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Synthetic test values only; never an AI prediction or approved production bundle. */
public final class OfficialContractSample {
    public static final JsonMapper JSON = JsonMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
    private OfficialContractSample() { }
    public static NormalizedScenario scenario() {
        return new BasicScenarioValidator().validate(new ScenarioInput("계약 시험 전시", "EXHIBITION", "계약 시험 입력",
                "FAC_SEMA_BUKSEOUL", "2026-11-16", "2026-11-29",
                new ScenarioInput.Schedule(List.of("SAT", "SUN"), "14:00", "20:00", null),
                null, null, null, null, null, null)).normalized();
    }
    public static AiDtos.JobResult result() {
        try (InputStream in = OfficialContractSample.class.getResourceAsStream("/bai11/official-result.json")) {
            return JSON.readValue(in, AiDtos.JobResult.class);
        } catch (java.io.IOException e) { throw new IllegalStateException(e); }
    }
    public static ExpectedRun expected() {
        return new ExpectedRun("sim_test_official", "aij_test_official", LocalDate.parse("2026-11-15"), DataMode.REAL,
                "contract_test_composite", "contract_test_snapshot", List.of(), scenario());
    }
    public static Support support() {
        return new Support(scenario().facilityId(), expected().dataSnapshotId(), expected().modelVersion(),
                LocalDate.parse("2026-11-16"), LocalDate.parse("2026-11-29"), Set.of(), Set.of(), false);
    }
    public static AiDtos.JobRequest request() {
        ExpectedRun ex = expected();
        return new AiDtos.JobRequest(ex.simulationId(), ex.forecastOrigin(), ex.dataSnapshotId(), ex.modelVersion(),
                ex.dataMode(), ex.scenario(), List.of());
    }
    @SuppressWarnings("unchecked") public static Map<String, Object> obj(Object value) { return (Map<String, Object>) value; }
    @SuppressWarnings("unchecked") public static List<Map<String, Object>> objects(Object value) { return (List<Map<String, Object>>) value; }
}
