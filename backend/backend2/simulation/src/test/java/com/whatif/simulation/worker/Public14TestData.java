package com.whatif.simulation.worker;

import com.whatif.aiclient.dto.AiDtos;
import com.whatif.aiclient.api.ExpectedRun;
import com.whatif.aiclient.model.OfficialFacilityMapping.Support;
import com.whatif.common.DataMode;
import com.whatif.simulation.domain.plan.PlanState;
import com.whatif.simulation.domain.simulation.*;
import com.whatif.simulation.persistence.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.*;
import java.util.List;
import java.util.Set;

/** All values are synthetic contract tests, never actual predictions or approved production data. */
public final class Public14TestData {
    public static final JsonMapper JSON=JsonMapper.builder().build();
    public static final Instant NOW=Instant.parse("2026-11-15T00:00:00Z");
    private Public14TestData() { }
    public static ObjectNode sample() {
        try(var input=Public14TestData.class.getResourceAsStream("/public14/result.json")) { return (ObjectNode)JSON.readTree(input); }
        catch(java.io.IOException e) { throw new IllegalStateException(e); }
    }
    public static AiDtos.JobResult ai(ObjectNode sample) {
        var prediction=sample.deepCopy();
        for(String key:List.of("contract_version","simulation_id","status","data_mode","forecast_origin","plan"))prediction.remove(key);
        var wire=JSON.createObjectNode();wire.put("ai_job_id","aij_test_official");wire.put("simulation_id",sample.get("simulation_id").asString());
        wire.put("status","COMPLETED");wire.put("data_mode","REAL");wire.set("forecast_origin",sample.get("forecast_origin"));wire.set("prediction",prediction);
        return new AiJson().readJobResult(JSON.writeValueAsString(wire));
    }
    public static AiDtos.JobRequest request() {
        var sample=sample();var wire=JSON.createObjectNode();wire.put("simulation_id",sample.get("simulation_id").asString());
        wire.set("forecast_origin",sample.get("forecast_origin"));wire.put("data_mode","REAL");wire.set("model_version",sample.get("model_version"));wire.set("data_snapshot_id",sample.get("data_snapshot_id"));
        wire.set("simulation_request",sample.get("plan").get("scenario"));wire.putArray("confirmed_attributes");
        return new AiJson().readJobRequest(JSON.writeValueAsString(wire));
    }
    public static Support support(boolean interval) {
        var r=request();return new Support(r.simulationRequest().facilityId(),r.dataSnapshotId(),r.modelVersion(),
                r.simulationRequest().startDate(),r.simulationRequest().endDate(),Set.of(),Set.of(),interval);
    }
    public static ExpectedRun expected() { var r=request();return new ExpectedRun(r.simulationId(),"aij_test_official",r.forecastOrigin(),DataMode.REAL,r.modelVersion(),r.dataSnapshotId(),List.of(),r.simulationRequest()); }
    public static PlanRow plan() {
        var s=sample();return new PlanRow("plan_contract_test",1,PlanState.SEALED,null,"[]",null,JSON.writeValueAsString(s.get("plan").get("scenario")),NOW,NOW);
    }
    public static SimulationRow row() {
        var r=request();return new SimulationRow(r.simulationId(),plan().planId(),"contract_test_idempotency","hash","request_test",
                "{}",JSON.writeValueAsString(sample().get("plan").get("facility")),"{}",new AiJson().writeJobRequest(r),"[]",null,
                DataMode.REAL,r.forecastOrigin(),r.dataSnapshotId(),r.modelVersion(),SimulationStatus.QUEUED,0,null,null,null,NOW,NOW,
                NOW.plusSeconds(180),DispatchState.PENDING,0,NOW,NOW.plusSeconds(30),1);
    }
    public static SimulationRow update(SimulationRow r,SimulationState state,String error,DispatchState dispatch,String job,long version) {
        return new SimulationRow(r.simulationId(),r.planId(),r.idempotencyKey(),r.publicRequestHash(),r.requestId(),r.normalizedRequestJson(),
                r.facilitySnapshotJson(),r.acceptedResponseJson(),r.aiRequestJson(),r.fallbackModelVersionsJson(),job,r.dataMode(),r.forecastOrigin(),
                r.dataSnapshotId(),r.modelVersion(),state.status(),state.progress(),state.currentStep(),state.failedStep(),error,r.createdAt(),NOW,
                r.deadlineAt(),dispatch,r.attempts(),NOW,state.isTerminal()?null:NOW.plusSeconds(30),version);
    }
}
