package com.whatif.simulation.result;

import com.whatif.aiclient.model.PythonSyncCompatibility;
import com.whatif.aiclient.model.OfficialFacilityMapping;
import com.whatif.aiclient.http.OpenApiResponseValidator;
import tools.jackson.databind.JsonNode;
import java.time.*;
import java.util.*;

/** Separate opt-in wire contract. Canonical Public 1.4.0 validators are NOT relaxed. */
public final class PythonSyncPublicContract {
    private static final OpenApiResponseValidator SCHEMA=schema(false);
    private static final OpenApiResponseValidator DAILY_SCHEMA=schema(true);
    private PythonSyncPublicContract(){}
    public static List<String> check(JsonNode r){return check(r,false);}
    private static List<String> check(JsonNode r,boolean daily){
        try{
            if(com.whatif.aiclient.model.PythonAiInsights.PUBLIC_VERSION.equals(r.path("contract_version").asString())) {
                var insight=r.get("ai_insights");com.whatif.aiclient.model.PythonAiInsights.validateStored(insight);
                if(!r.at("/plan/scenario/start_date").equals(insight.get("requested_start_date"))
                        ||!r.at("/plan/scenario/end_date").equals(insight.get("requested_end_date")))bad();
                var old=((tools.jackson.databind.node.ObjectNode)r).deepCopy();old.remove("ai_insights");
                old.put("contract_version",PythonSyncCompatibility.VERSION);return check(old,true);
            }
            var shape=(daily?DAILY_SCHEMA:SCHEMA).validate("SimulationResult",r);if(!shape.isEmpty())return shape;
            PythonSyncCompatibility.keys(r,"contract_version","simulation_id","status","data_mode","forecast_origin","plan","target_definition","prediction","deployment_declaration");
            if(!PythonSyncCompatibility.VERSION.equals(r.get("contract_version").asString())||!"COMPLETED".equals(r.get("status").asString())||!"REAL".equals(r.get("data_mode").asString()))bad();
            text(r.get("simulation_id"));var plan=r.get("plan");PythonSyncCompatibility.keys(plan,"plan_id","plan_version","facility","scenario");text(plan.get("plan_id"));
            if(!plan.get("plan_version").isIntegralNumber()||plan.get("plan_version").asInt()<1)bad();
            var scenario=plan.get("scenario");if(!(daily?DAILY_SCHEMA:OpenApiResponseValidator.fromClasspath()).validate("NormalizedScenario",scenario).isEmpty())bad();
            if(daily){var st=scenario.at("/operating_schedule/start_time");var et=scenario.at("/operating_schedule/end_time");
                if(st.isNull()!=et.isNull()||(!st.isNull()&&!LocalTime.parse(st.asString()).isBefore(LocalTime.parse(et.asString()))))bad();}
            String facility=scenario.get("facility_id").asString();if(!OfficialFacilityMapping.KEYS.containsKey(facility)||!("EXHIBITION".equals(scenario.get("event_type").asString())
                    ||List.of("PERFORMANCE","EDUCATION").contains(scenario.get("event_type").asString())&&OfficialFacilityMapping.VENUES.containsKey(facility)))bad();   // 채택안: 예술의전당·세종·국중박은 공연도
            var f=plan.get("facility");PythonSyncCompatibility.keys(f,"facility_id","name","facility_type","region","address","lat","lon","indoor_outdoor");
            if(!facility.equals(f.get("facility_id").asString())||!OfficialFacilityMapping.NAMES.get(facility).equals(f.get("name").asString()))bad();text(f.get("facility_type"));
            for(String k:List.of("region","address","indoor_outdoor"))if(!f.get(k).isNull()&&!f.get(k).isString())bad();
            for(String k:List.of("lat","lon"))if(!f.get(k).isNull()&&!f.get(k).isNumber())bad();
            var start=LocalDate.parse(scenario.get("start_date").asString());var end=LocalDate.parse(scenario.get("end_date").asString());var origin=LocalDate.parse(r.get("forecast_origin").asString());
            long days=java.time.temporal.ChronoUnit.DAYS.between(start,end)+1;if(!start.isAfter(origin)&&!(Boolean.getBoolean("whatif.demo.allow-past")&&OfficialFacilityMapping.VENUES.containsKey(facility))||days<(OfficialFacilityMapping.VENUES.containsKey(facility)?1:7)||days>182)bad();   // 채택안: 예술의전당·세종·국중박은 하루 공연도
            var target=r.get("target_definition");PythonSyncCompatibility.keys(target,"target","unit","aggregation_unit","point_estimate_type","is_unique_persons");
            if(!"OFFICIAL_ATTENDANCE".equals(target.get("target").asString())||!"PERSONS".equals(target.get("unit").asString())
                    ||!"REQUEST_RELATIVE_7_DAY_OPERATING_DAYS".equals(target.get("aggregation_unit").asString())
                    ||!"REPORTED_ROUNDED_TO_NEAREST_10".equals(target.get("point_estimate_type").asString())||!target.get("is_unique_persons").isNull())bad();
            PythonSyncCompatibility.validateStored(r.get("prediction"));
            for(var week:r.get("prediction").get("weekly_reported")){
                var ws=start.plusDays((week.get("window_index").asInt()-1)*7L);var we=ws.plusDays(6).isAfter(end)?end:ws.plusDays(6);
                var first=LocalDate.parse(week.get("operating_start_date").asString());var last=LocalDate.parse(week.get("operating_end_date").asString());
                if(ws.isAfter(end)||first.isBefore(ws)||last.isAfter(we))bad();
            }
            var declaration=r.get("deployment_declaration");PythonSyncCompatibility.keys(declaration,"model_version","data_snapshot_id","execution_verified");
            if(!declaration.get("model_version").asString().matches("official_[a-f0-9]{64}")||!declaration.get("data_snapshot_id").asString().matches("snapshot_[a-f0-9]{64}")
                    ||!declaration.get("execution_verified").isBoolean()||declaration.get("execution_verified").asBoolean())bad();
            return List.of();
        }catch(RuntimeException e){return List.of("Invalid explicit Python rounded compatibility result");}
    }
    private static void text(JsonNode n){if(n==null||!n.isString()||n.asString().isBlank()||n.asString().length()>100)bad();}
    private static void bad(){throw new IllegalArgumentException("Python sync compatibility contract");}
    private static OpenApiResponseValidator schema(boolean daily){
        try(var in=PythonSyncPublicContract.class.getResourceAsStream("/contract/python-sync-compat-1.json")){
            if(in==null)throw new IllegalStateException("Missing Python compatibility schema");
            var document=tools.jackson.databind.json.JsonMapper.builder().build().readTree(in);
            if(daily){
                ((tools.jackson.databind.node.ObjectNode)document.at("/components/schemas/NormalizedScenario/properties/description")).put("minLength",0);
                for(String key:List.of("start_time","end_time"))((tools.jackson.databind.node.ObjectNode)document.at("/components/schemas/NormalizedSchedule/properties/"+key)).put("nullable",true);
            }
            return new OpenApiResponseValidator(document);
        }catch(java.io.IOException e){throw new IllegalStateException("Invalid Python compatibility schema",e);}
    }
}
