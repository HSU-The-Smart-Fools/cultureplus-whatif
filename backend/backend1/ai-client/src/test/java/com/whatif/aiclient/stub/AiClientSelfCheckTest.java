package com.whatif.aiclient.stub;

import com.whatif.aiclient.api.ExpectedRun;
import com.whatif.aiclient.api.ResultCheck;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.common.DataMode;
import com.whatif.scenario.model.NormalizedScenario;
import com.whatif.scenario.model.ScenarioInput;
import com.whatif.scenario.stub.BasicScenarioValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 셀프체크 SC-14~19 이관. examples는 Jackson으로 읽는다(실제 I05 응답도 Jackson으로 파싱된다). */
class AiClientSelfCheckTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final LocalDate ORIGIN = LocalDate.parse("2026-10-14");

    static final NormalizedScenario SCENARIO = new BasicScenarioValidator().validate(new ScenarioInput(
            "주말 미디어아트 특별전", "EXHIBITION", "주말 오후 실내에서 진행하는 미디어아트 전시", "FAC_DEMO_001", "2026-11-16", "2026-11-29",
            new ScenarioInput.Schedule(List.of("SAT", "SUN"), "14:00", "20:00", null),
            new ScenarioInput.FeeInput("PAID", 5000L, null, "PER_PERSON"), "INDOOR",
            new ScenarioInput.TargetAudienceInput(List.of("20S", "30S"), null), null, null, null)).normalized();

    static final ExpectedRun EXPECTED = new ExpectedRun("SIM_DEMO_001", "JOB_DEMO_001", ORIGIN, DataMode.MOCK,
            "mock_fixture_1.3", "mock_20261014_v1", List.of("mock_fallback_1.3"), SCENARIO);

    final EnvelopeAiResultValidator rv = new EnvelopeAiResultValidator();

    @SuppressWarnings("unchecked")
    static Map<String, Object> example(String file) {
        return JSON.readValue(Path.of(System.getProperty("contract.examples"), file).toFile(), Map.class);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> prediction(String file) { return (Map<String, Object>) example(file).get("prediction"); }

    static AiDtos.JobResult result(String jobId, String status, Map<String, Object> prediction) {
        return new AiDtos.JobResult(jobId, "SIM_DEMO_001", status, DataMode.MOCK, ORIGIN, prediction);
    }

    @Test
    @DisplayName("[SC-14] result validator accepts examples/17")
    void accepts17() {
        ResultCheck c = rv.check(EXPECTED, result("JOB_DEMO_001", "COMPLETED", prediction("17_internal_job_result.json")));
        assertTrue(c.ok(), c.violations().toString());
    }

    @Test
    @DisplayName("[SC-15] result validator accepts examples/26 FALLBACK")
    void accepts26Fallback() {
        ResultCheck c = rv.check(EXPECTED, result("JOB_DEMO_001", "FALLBACK", prediction("26_internal_job_result_fallback.json")));
        assertTrue(c.ok(), c.violations().toString());
    }

    @Test
    @DisplayName("[SC-16] result validator accepts examples/25 Before unavailable")
    void accepts25BeforeUnavailable() {
        ResultCheck c = rv.check(EXPECTED, result("JOB_DEMO_001", "COMPLETED", example("25_result_before_unavailable.json")));
        assertTrue(c.ok(), c.violations().toString());
    }

    @Test
    @DisplayName("[SC-17] result validator rejects Before from different model")
    @SuppressWarnings("unchecked")
    void rejectsBeforeFromDifferentModel() {
        Map<String, Object> p = prediction("17_internal_job_result.json");
        ((List<Map<String, Object>>) p.get("scenario_runs")).get(1).put("model_version", "other");
        assertFalse(rv.check(EXPECTED, result("JOB_DEMO_001", "COMPLETED", p)).ok());
    }

    @Test
    @DisplayName("[SC-18] result validator rejects wrong ai_job_id")
    void rejectsWrongJobId() {
        assertFalse(rv.check(EXPECTED, result("JOB_X", "COMPLETED", prediction("17_internal_job_result.json"))).ok());
    }

    @Test
    @DisplayName("[SC-19] fixture client: same simulation_id → same ai_job_id")
    void fixtureClientIdempotent() {
        Map<String, Object> p = prediction("17_internal_job_result.json");
        FixtureInternalAiClient cli = new FixtureInternalAiClient(() -> p);
        AiDtos.JobRequest req = new AiDtos.JobRequest("SIM_A", ORIGIN, "mock_20261014_v1", "mock_fixture_1.3", DataMode.MOCK, SCENARIO, List.of());
        assertEquals(cli.createJob(req, "req-1").aiJobId(), cli.createJob(req, "req-2").aiJobId());
    }
}
