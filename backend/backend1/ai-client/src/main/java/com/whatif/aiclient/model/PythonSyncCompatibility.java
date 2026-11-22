package com.whatif.aiclient.model;

import com.whatif.aiclient.api.ExpectedRun;
import com.whatif.aiclient.http.SyncFailure;
import com.whatif.common.error.ApiErrorCode;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.math.*;
import java.time.*;
import java.util.*;

/** Explicit, lossless reported-value contract for FINAL Python v3.2. NOT canonical Public 1.4.0. */
public final class PythonSyncCompatibility {
    public static final String VERSION="1.4.0-python-sync-compat.1";
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private PythonSyncCompatibility(){}
    public static Map<String,Object> reported(ExpectedRun expected,JsonNode result){
        var simulation=result.path("simulation");var summary=simulation.path("summary");
        if(!"COMPLETED".equals(simulation.path("status").asString())
                ||!OfficialFacilityMapping.KEYS.get(expected.scenario().facilityId()).equals(simulation.path("facility").path("id").asString()))bad();
        var p=JSON.createObjectNode();p.put("transport_contract",VERSION);
        var period=p.putObject("period_reported");
        period.put("before",visitor(summary.get("baseline_visitors"),false));period.put("after",visitor(summary.get("with_program_visitors"),false));
        var attendance=result.path("program_attendance");
        if(attendance.isMissingNode() || attendance.isNull())period.putNull("program_participants");
        else period.put("program_participants",visitor(attendance.get("predicted"),false));
        period.put("absolute_change",visitor(summary.get("delta"),true));period.set("percent_change",percent(summary.get("delta_pct")));
        period.put("percent_reason_code",summary.get("delta_pct").isNull()?"PYTHON_PERCENT_NOT_PROVIDED_OR_NONFINITE":null);
        var source=simulation.path("weekly");if(!source.isArray()||source.isEmpty()||source.size()>27)bad();
        var weeks=p.putArray("weekly_reported");BigDecimal b=BigDecimal.ZERO,a=BigDecimal.ZERO;
        for(var w:source){var out=weeks.addObject();
            out.put("window_index",integer(w.get("week")));out.put("operating_day_count",integer(w.get("days")));
            out.put("operating_start_date",date(w.get("start")));out.put("operating_end_date",date(w.get("end")));
            var before=visitor(w.get("baseline"),false);var after=visitor(w.get("with_program"),false);b=b.add(before);a=a.add(after);
            out.put("before",before);out.put("after",after);out.set("percent_change",percent(w.get("delta_pct")));
            out.put("percent_reason_code",w.get("delta_pct").isNull()?"PYTHON_PERCENT_NOT_PROVIDED_OR_NONFINITE":null);
        }
        var consistency=p.putObject("consistency");consistency.put("before_weekly_sum",b);consistency.put("after_weekly_sum",a);
        consistency.put("before_period_matches_weekly_sum",b.compareTo(period.get("before").decimalValue())==0);
        consistency.put("after_period_matches_weekly_sum",a.compareTo(period.get("after").decimalValue())==0);
        consistency.put("delta_matches_reported_period",period.get("absolute_change").decimalValue().compareTo(period.get("after").decimalValue().subtract(period.get("before").decimalValue()))==0);
        p.put("rounding","VISITORS_NEAREST_10_PERCENT_ONE_DECIMAL");p.put("raw_daily_available",false);
        p.putNull("prediction_interval");p.put("interval_reason_code","INTERVAL_NOT_VALIDATED_FOR_SCHEDULE");
        var provenance=p.putObject("provenance");provenance.put("api_version_reported","1.0");provenance.put("model_version_reported","3.2");
        provenance.putNull("executed_model_version");provenance.putNull("data_snapshot_id_reported");provenance.putNull("feature_id_reported");
        provenance.put("execution_attestation","NOT_PROVIDED_BY_PYTHON_API");provenance.put("forecast_origin_usage","BACKEND_ADMISSION_ONLY_NOT_MODEL_CUTOFF");
        p.putArray("limitations").add("NOT_CAUSAL").add("MODEL_CONDITIONAL_DIFFERENCE").add("DAILY_GRAIN_ONLY")
                .add("TEXT_NOT_USED_IN_TOTAL").add("FEE_NOT_USED_IN_TOTAL").add("TARGET_NOT_USED_IN_TOTAL")
                .add("INDEPENDENTLY_ROUNDED_TOTALS").add("EXECUTION_METADATA_NOT_ATTESTED").add("MODEL_VALIDATION_NOT_INDEPENDENTLY_VERIFIED");
        @SuppressWarnings("unchecked") Map<String,Object> output=JSON.convertValue(p,Map.class);return output;
    }
    public static void validate(ExpectedRun expected,Map<String,Object> prediction,List<OfficialFacilityMapping.Support> supports){
        validateStored(JSON.valueToTree(prediction));
        if(PythonAiInsights.PUBLIC_VERSION.equals(prediction.get("transport_contract"))) {
            var insight=JSON.valueToTree(prediction.get(PythonAiInsights.INTERNAL_KEY));
            if(!expected.scenario().startDate().toString().equals(insight.path("requested_start_date").asString())
                ||!expected.scenario().endDate().toString().equals(insight.path("requested_end_date").asString()))bad();
        }
        var support=supports.stream().filter(s->s.facilityId().equals(expected.scenario().facilityId())&&s.modelVersion().equals(expected.modelVersion())&&s.snapshotId().equals(expected.dataSnapshotId())).findFirst().orElseThrow(()->new SyncFailure(ApiErrorCode.AI_RESPONSE_INVALID,false));
        var sc=expected.scenario();var weeks=JSON.valueToTree(prediction).get("weekly_reported");int i=0,index=1;
        for(LocalDate start=sc.startDate();!start.isAfter(sc.endDate());start=start.plusDays(7),index++){
            LocalDate end=start.plusDays(6).isAfter(sc.endDate())?sc.endDate():start.plusDays(6);var days=support.operatingDays(start,end,sc.operatingSchedule());
            if(days.isEmpty())continue;if(i>=weeks.size())bad();var w=weeks.get(i++);
            if(w.get("window_index").asInt()!=index||w.get("operating_day_count").asInt()!=days.size()
                    ||!days.getFirst().equals(w.get("operating_start_date").asString())||!days.getLast().equals(w.get("operating_end_date").asString()))bad();
        }
        if(i!=weeks.size())bad();
    }
    /** Validates persisted arithmetic flags without "repairing" mismatched reported numbers. */
    public static void validateStored(JsonNode p){
        if(PythonAiInsights.PUBLIC_VERSION.equals(p.path("transport_contract").asString())) {
            PythonAiInsights.validateStored(p.get(PythonAiInsights.INTERNAL_KEY));
            var core=((tools.jackson.databind.node.ObjectNode)p).deepCopy();
            core.remove(PythonAiInsights.INTERNAL_KEY);core.put("transport_contract",VERSION);
            validateStored(core);return;
        }
        keys(p,"transport_contract","period_reported","weekly_reported","consistency","rounding","raw_daily_available","prediction_interval","interval_reason_code","provenance","limitations");
        if(!VERSION.equals(p.get("transport_contract").asString())||!"VISITORS_NEAREST_10_PERCENT_ONE_DECIMAL".equals(p.get("rounding").asString())
                ||!p.get("raw_daily_available").isBoolean()||p.get("raw_daily_available").asBoolean()||!p.get("prediction_interval").isNull()
                ||!"INTERVAL_NOT_VALIDATED_FOR_SCHEDULE".equals(p.get("interval_reason_code").asString()))bad();
        var period=p.get("period_reported");
        if(period!=null && period.has("program_participants")){
            keys(period,"before","after","program_participants","absolute_change","percent_change","percent_reason_code");
            if(!period.get("program_participants").isNull())visitor(period.get("program_participants"),false);
        }else keys(period,"before","after","absolute_change","percent_change","percent_reason_code");
        percentReason(period);
        BigDecimal before=visitor(period.get("before"),false),after=visitor(period.get("after"),false),delta=visitor(period.get("absolute_change"),true);percent(period.get("percent_change"));
        var weeks=p.get("weekly_reported");if(!weeks.isArray()||weeks.isEmpty()||weeks.size()>27)bad();
        BigDecimal b=BigDecimal.ZERO,a=BigDecimal.ZERO;int previous=0;
        for(var w:weeks){keys(w,"window_index","operating_day_count","operating_start_date","operating_end_date","before","after","percent_change","percent_reason_code");percentReason(w);
            int index=integer(w.get("window_index")),count=integer(w.get("operating_day_count"));
            if(index<=previous||index>27||count<1||count>7)bad();previous=index;
            if(LocalDate.parse(date(w.get("operating_end_date"))).isBefore(LocalDate.parse(date(w.get("operating_start_date")))))bad();
            b=b.add(visitor(w.get("before"),false));a=a.add(visitor(w.get("after"),false));percent(w.get("percent_change"));
        }
        var c=p.get("consistency");keys(c,"before_weekly_sum","after_weekly_sum","before_period_matches_weekly_sum","after_period_matches_weekly_sum","delta_matches_reported_period");
        if(b.compareTo(c.get("before_weekly_sum").decimalValue())!=0||a.compareTo(c.get("after_weekly_sum").decimalValue())!=0)bad();
        flag(c,"before_period_matches_weekly_sum",b.compareTo(before)==0);flag(c,"after_period_matches_weekly_sum",a.compareTo(after)==0);flag(c,"delta_matches_reported_period",delta.compareTo(after.subtract(before))==0);
        var v=p.get("provenance");keys(v,"api_version_reported","model_version_reported","executed_model_version","data_snapshot_id_reported","feature_id_reported","execution_attestation","forecast_origin_usage");
        if(!"1.0".equals(v.get("api_version_reported").asString())||!"3.2".equals(v.get("model_version_reported").asString())
                ||!v.get("executed_model_version").isNull()||!v.get("data_snapshot_id_reported").isNull()||!v.get("feature_id_reported").isNull()
                ||!"NOT_PROVIDED_BY_PYTHON_API".equals(v.get("execution_attestation").asString())||!"BACKEND_ADMISSION_ONLY_NOT_MODEL_CUTOFF".equals(v.get("forecast_origin_usage").asString()))bad();
        var expected=List.of("NOT_CAUSAL","MODEL_CONDITIONAL_DIFFERENCE","DAILY_GRAIN_ONLY","TEXT_NOT_USED_IN_TOTAL","FEE_NOT_USED_IN_TOTAL","TARGET_NOT_USED_IN_TOTAL","INDEPENDENTLY_ROUNDED_TOTALS","EXECUTION_METADATA_NOT_ATTESTED","MODEL_VALIDATION_NOT_INDEPENDENTLY_VERIFIED");
        if(!JSON.valueToTree(expected).equals(p.get("limitations")))bad();
    }
    public static void keys(JsonNode n,String... expected){if(n==null||!n.isObject()||!new HashSet<>(n.propertyNames()).equals(Set.of(expected)))bad();}
    private static void flag(JsonNode n,String k,boolean expected){if(!n.get(k).isBoolean()||n.get(k).asBoolean()!=expected)bad();}
    private static void percentReason(JsonNode n){if(n.get("percent_change").isNull()){if(!"PYTHON_PERCENT_NOT_PROVIDED_OR_NONFINITE".equals(n.get("percent_reason_code").asString()))bad();}else if(!n.get("percent_reason_code").isNull())bad();}
    private static BigDecimal visitor(JsonNode n,boolean signed){if(n==null||!n.isNumber())bad();var d=n.decimalValue();
        if(d.precision()>18||d.scale()>2||(!signed&&d.signum()<0)||d.remainder(BigDecimal.TEN).signum()!=0)bad();return d;}
    private static JsonNode percent(JsonNode n){if(n==null)bad();if(n.isNull())return n;if(!n.isNumber()||n.decimalValue().precision()>18||n.decimalValue().stripTrailingZeros().scale()>1)bad();return n;}
    private static int integer(JsonNode n){if(n==null||!n.isIntegralNumber()||!n.canConvertToInt())bad();return n.asInt();}
    private static String date(JsonNode n){if(n==null||!n.isString())bad();return LocalDate.parse(n.asString()).toString();}
    private static void bad(){throw new SyncFailure(ApiErrorCode.AI_RESPONSE_INVALID,false);}
}
