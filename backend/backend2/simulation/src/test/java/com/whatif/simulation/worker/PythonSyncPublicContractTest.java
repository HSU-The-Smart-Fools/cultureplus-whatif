package com.whatif.simulation.worker;

import com.whatif.aiclient.model.PythonSyncCompatibility;
import com.whatif.simulation.result.PublicResultContract;
import org.junit.jupiter.api.*;
import tools.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;

class PythonSyncPublicContractTest {
    static final tools.jackson.databind.json.JsonMapper JSON=Public14TestData.JSON;
    static ObjectNode sample(){
        var canonical=Public14TestData.sample();var source=JSON.createObjectNode();var sim=source.putObject("simulation");
        sim.put("status","COMPLETED");sim.putObject("facility").put("id","SeMA_북서울미술관");
        var summary=sim.putObject("summary");summary.put("baseline_visitors",300);summary.put("with_program_visitors",340);summary.put("delta",30);summary.put("delta_pct",10);
        source.putObject("program_attendance").put("predicted",80);
        var weeks=sim.putArray("weekly");for(var w:canonical.get("weekly_predictions")){
            var v=weeks.addObject();var days=w.at("/week/program_operating_days");v.set("week",w.at("/week/window_index"));v.put("days",days.size());
            v.set("start",days.get(0));v.set("end",days.get(days.size()-1));v.set("baseline",w.get("baseline"));v.set("with_program",w.at("/with_program/estimate"));v.put("delta_pct",10);
        }
        var root=JSON.createObjectNode();for(String k:List.of("simulation_id","status","data_mode","forecast_origin","plan"))root.set(k,canonical.get(k));
        root.put("contract_version",PythonSyncCompatibility.VERSION);root.set("prediction",JSON.valueToTree(PythonSyncCompatibility.reported(Public14TestData.expected(),source)));
        var t=root.putObject("target_definition");t.put("target","OFFICIAL_ATTENDANCE");t.put("unit","PERSONS");t.put("aggregation_unit","REQUEST_RELATIVE_7_DAY_OPERATING_DAYS");t.put("point_estimate_type","REPORTED_ROUNDED_TO_NEAREST_10");t.putNull("is_unique_persons");
        var d=root.putObject("deployment_declaration");d.put("model_version","official_"+"1".repeat(64));d.put("data_snapshot_id","snapshot_"+"2".repeat(64));d.put("execution_verified",false);return root;
    }
    @Test void explicitCompatibilityPreservesMismatch(){var root=sample();assertEquals(List.of(),PublicResultContract.check(root));
        assertEquals(80,root.at("/prediction/period_reported/program_participants").intValue());
        assertEquals(340,root.at("/prediction/period_reported/after").asInt());assertEquals(330,root.at("/prediction/consistency/after_weekly_sum").asInt());
        assertFalse(root.at("/prediction/consistency/after_period_matches_weekly_sum").asBoolean());assertFalse(root.at("/prediction/consistency/delta_matches_reported_period").asBoolean());
    }
    @Test void acceptsUnavailableAndHistoricalAttendance(){
        var root=sample();var period=(ObjectNode)root.at("/prediction/period_reported");
        period.putNull("program_participants");assertEquals(List.of(),PublicResultContract.check(root));
        period.remove("program_participants");assertEquals(List.of(),PublicResultContract.check(root));
    }
    @Test void canonicalPublic14IsStillStrict(){var root=sample();root.put("contract_version","1.4.0");assertFalse(PublicResultContract.check(root).isEmpty());}
    @TestFactory Stream<DynamicTest> rejectsFalseClaimsAndCorruption(){return Stream.of("metadata","raw","interval","consistency","extra","version","bounds","target").map(name->DynamicTest.dynamicTest(name,()->{
        var r=sample();switch(name){
            case "metadata"->((ObjectNode)r.at("/prediction/provenance")).put("executed_model_version","3.2");
            case "raw"->((ObjectNode)r.get("prediction")).put("raw_daily_available",true);
            case "interval"->((ObjectNode)r.get("prediction")).put("prediction_interval",123);
            case "consistency"->((ObjectNode)r.at("/prediction/consistency")).put("after_period_matches_weekly_sum",true);
            case "extra"->r.put("invented_field",true);
            case "version"->r.put("contract_version","1.4.0-python-sync-compat.999");
            case "bounds"->((ObjectNode)r.at("/prediction/weekly_reported/0")).put("operating_start_date","2020-01-01");
            case "target"->((ObjectNode)r.get("target_definition")).put("point_estimate_type","UNSPECIFIED");
        }assertFalse(PublicResultContract.check(r).isEmpty());
    }));}
}
