package com.whatif.simulation.worker;

import com.whatif.aiclient.dto.AiDtos.JobResult;
import com.whatif.aiclient.model.PredictionSemantics;
import com.whatif.simulation.persistence.PlanRow;
import com.whatif.simulation.persistence.SimulationRow;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 검증된 I05 결과 → P08 SimulationResult (openapi SimulationResult, examples/11).
 *
 * <p>SimulationResult = 봉투 + plan + PredictionPayload 21개 키. 수치·문구는 하나도 만들지 않는다.
 * <ul>
 *   <li>contract_version: validated metric selects 1.3.0 or explicitly enabled 1.4.0</li>
 *   <li>simulation_id·data_mode·forecast_origin: 접수 때 저장한 simulation 행</li>
 *   <li>status: 검증을 통과한 I05 status(COMPLETED|FALLBACK)</li>
 *   <li>plan.plan_id·plan_version·scenario: SEALED plan 행(scenario_jsonb = 확정 NormalizedScenario)</li>
 *   <li>plan.facility: 접수 때 저장한 facility_snapshot_jsonb에서 openapi Facility 8개 키만(additionalProperties:false)</li>
 *   <li>나머지 21개 키: AI prediction을 그대로(키 누락·추가가 있으면 AI 응답 오류)</li>
 * </ul>
 */
final class PublicResultComposer {

    static final String CONTRACT_VERSION = "1.3.0";
    private final boolean officialEnabled;

    PublicResultComposer() { this(false); }
    PublicResultComposer(boolean officialEnabled) { this.officialEnabled = officialEnabled; }

    /** openapi PredictionPayload.required (additionalProperties:false), 계약 순서. */
    static final List<String> PREDICTION_KEYS = List.of(
            "target_definition", "data_snapshot_id", "source_cutoffs", "model_version", "executed_model_version",
            "scenario_runs", "baseline", "weekly_predictions", "period_summary", "comparison", "audience", "dwell",
            "historical_analogs", "applied_features", "omitted_features_with_reasons", "input_application",
            "data_quality", "validation_metrics", "limitations", "unavailable_metrics", "fallback_reason_code");

    /** openapi Facility.required (additionalProperties:false), 계약 순서. */
    static final List<String> FACILITY_KEYS = List.of(
            "facility_id", "name", "facility_type", "region", "address", "lat", "lon", "indoor_outdoor");

    /** AI 결과가 계약 구조가 아님 → FAILED + AI_RESPONSE_INVALID. */
    static final class InvalidAiResultException extends RuntimeException {
        InvalidAiResultException(String message) {
            super(message);
        }
    }

    private final JsonMapper mapper = JsonMapper.builder().build();

    /**
     * @throws InvalidAiResultException AI prediction 구조가 계약과 다름
     * @throws IllegalStateException    B2가 저장한 접수 정보(plan·facility snapshot)가 결과를 만들 수 없음(B2 데이터 문제)
     */
    String compose(SimulationRow simulation, PlanRow plan, JobResult result) {
        return composePrediction(simulation,plan,result.prediction(),result.status(),result.dataMode());
    }

    String composePrediction(SimulationRow simulation,PlanRow plan,Map<String,Object> prediction,String status,com.whatif.common.DataMode mode) {
        if(prediction!=null&&(com.whatif.aiclient.model.PythonSyncCompatibility.VERSION.equals(prediction.get("transport_contract"))||com.whatif.aiclient.model.PythonAiInsights.PUBLIC_VERSION.equals(prediction.get("transport_contract"))))
            return composeCompatibility(simulation,plan,prediction,status,mode);
        if (prediction == null) {
            throw new InvalidAiResultException("prediction missing");
        }
        if (PredictionSemantics.official(prediction) && !officialEnabled) {
            throw new InvalidAiResultException("Public 1.4.0 is disabled until schema and Frontend are deployed");
        }
        if (PredictionSemantics.official(prediction)
                && (simulation.dataMode() != com.whatif.common.DataMode.REAL || mode != com.whatif.common.DataMode.REAL)) {
            throw new InvalidAiResultException("Official attendance requires an explicit REAL bundle");
        }
        Set<String> missing = new LinkedHashSet<>(PREDICTION_KEYS);
        missing.removeAll(prediction.keySet());
        List<String> extra = new ArrayList<>(prediction.keySet());
        extra.removeAll(PREDICTION_KEYS);
        if (!missing.isEmpty() || !extra.isEmpty()) {
            throw new InvalidAiResultException("prediction keys differ from contract: missing=" + missing + " extra=" + extra);
        }
        if (!simulation.planId().equals(plan.planId()) || plan.scenarioJson() == null) {
            throw new IllegalStateException("plan " + plan.planId() + " is not the sealed plan of " + simulation.simulationId());
        }

        ObjectNode out = mapper.createObjectNode();
        try { out.put("contract_version", PredictionSemantics.publicVersion(prediction)); }
        catch (IllegalArgumentException e) { throw new InvalidAiResultException("Unsupported prediction semantics"); }
        out.put("simulation_id", simulation.simulationId());
        out.put("status", status);
        out.put("data_mode", simulation.dataMode().name());
        out.put("forecast_origin", simulation.forecastOrigin().toString());

        ObjectNode planNode = out.putObject("plan");
        planNode.put("plan_id", plan.planId());
        planNode.put("plan_version", plan.version());
        planNode.set("facility", facility(simulation));
        planNode.set("scenario", mapper.readTree(plan.scenarioJson()));

        for (String key : PREDICTION_KEYS) {
            out.set(key, mapper.valueToTree(prediction.get(key)));
        }
        try { com.whatif.simulation.result.PublicResultContract.requireValid(out); }
        catch(IllegalArgumentException e) { throw new InvalidAiResultException(e.getMessage()); }
        return mapper.writeValueAsString(out);
    }

    private ObjectNode facility(SimulationRow simulation) {
        JsonNode snapshot = mapper.readTree(simulation.facilitySnapshotJson());
        ObjectNode facility = mapper.createObjectNode();
        for (String key : FACILITY_KEYS) {
            if (!snapshot.has(key)) {
                throw new IllegalStateException("facility_snapshot_jsonb of " + simulation.simulationId() + " lacks " + key);
            }
            facility.set(key, snapshot.get(key));
        }
        return facility;
    }
    private String composeCompatibility(SimulationRow simulation,PlanRow plan,Map<String,Object> prediction,String status,com.whatif.common.DataMode mode){
        if(!officialEnabled||mode!=com.whatif.common.DataMode.REAL||simulation.dataMode()!=mode||!"COMPLETED".equals(status)||!simulation.planId().equals(plan.planId()))
            throw new InvalidAiResultException("Explicit Python compatibility creation is disabled or mixed");
        var out=mapper.createObjectNode();out.put("contract_version",(String)prediction.get("transport_contract"));
        out.put("simulation_id",simulation.simulationId());out.put("status",status);out.put("data_mode","REAL");out.put("forecast_origin",simulation.forecastOrigin().toString());
        var p=out.putObject("plan");p.put("plan_id",plan.planId());p.put("plan_version",plan.version());p.set("facility",facility(simulation));p.set("scenario",mapper.readTree(plan.scenarioJson()));
        // Extension request is disclosed in ai_insights.extensions.request, preserving the legacy scenario schema.
        ((tools.jackson.databind.node.ObjectNode)p.get("scenario")).remove("ai_options");
        var target=out.putObject("target_definition");target.put("target","OFFICIAL_ATTENDANCE");target.put("unit","PERSONS");target.put("aggregation_unit","REQUEST_RELATIVE_7_DAY_OPERATING_DAYS");
        target.put("point_estimate_type","REPORTED_ROUNDED_TO_NEAREST_10");target.putNull("is_unique_persons");
        boolean insights=com.whatif.aiclient.model.PythonAiInsights.PUBLIC_VERSION.equals(prediction.get("transport_contract"));
        out.set("prediction",mapper.valueToTree(insights?com.whatif.aiclient.model.PythonAiInsights.core(prediction):prediction));
        if(insights)out.set("ai_insights",mapper.valueToTree(prediction.get(com.whatif.aiclient.model.PythonAiInsights.INTERNAL_KEY)));
        var declaration=out.putObject("deployment_declaration");
        declaration.put("model_version",simulation.modelVersion());declaration.put("data_snapshot_id",simulation.dataSnapshotId());declaration.put("execution_verified",false);
        com.whatif.simulation.result.PublicResultContract.requireValid(out);return out.toString();
    }
}
