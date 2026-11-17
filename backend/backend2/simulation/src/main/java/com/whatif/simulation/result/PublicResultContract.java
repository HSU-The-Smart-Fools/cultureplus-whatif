package com.whatif.simulation.result;

import com.whatif.aiclient.http.OpenApiResponseValidator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Stored wire version chooses validation. Never depends on current flags, live models or manifests. */
public final class PublicResultContract {
    private static final OpenApiResponseValidator LEGACY=OpenApiResponseValidator.fromClasspath();
    private static final OpenApiResponseValidator OFFICIAL=officialSchema();
    private PublicResultContract() { }

    public static List<String> check(JsonNode result) {
        if(result==null || !result.isObject() || !result.path("contract_version").isString()) return List.of("public result: missing contract version");
        String version=result.get("contract_version").asString();
        if(LocalPythonTestResult.isLocal(version))return LocalPythonTestResult.check(result);
        if(version.equals(com.whatif.aiclient.model.PythonSyncCompatibility.VERSION)||version.equals(com.whatif.aiclient.model.PythonAiInsights.PUBLIC_VERSION))return PythonSyncPublicContract.check(result);
        OpenApiResponseValidator schema=switch(version) {
            case "1.3.0" -> LEGACY;
            case "1.4.0" -> OFFICIAL;
            default -> null;
        };
        if(schema==null)return List.of("public result: unsupported contract version");
        var violations=new ArrayList<>(schema.validate("SimulationResult",result));
        if(!violations.isEmpty())return List.copyOf(violations);
        if(version.equals("1.3.0"))return List.of(); // Existing stored array order and legacy semantics remain untouched.
        officialRules(result,violations);
        return List.copyOf(violations);
    }
    public static void requireValid(JsonNode result) {
        List<String> errors=check(result);
        if(!errors.isEmpty())throw new IllegalArgumentException("Invalid stored/public result contract: "+errors.getFirst());
    }
    private static OpenApiResponseValidator officialSchema() {
        try(var input=PublicResultContract.class.getResourceAsStream("/contract/public-result-1.4.json")) {
            if(input==null)throw new IllegalStateException("Public 1.4 schema missing");
            return new OpenApiResponseValidator(JsonMapper.builder().build().readTree(input));
        } catch(java.io.IOException e) { throw new IllegalStateException("Cannot load Public 1.4 schema",e); }
    }
    private static void officialRules(JsonNode r,List<String> errors) {
        JsonNode ps=r.get("period_summary"),sc=r.get("plan").get("scenario");
        if(!com.whatif.aiclient.model.OfficialFacilityMapping.KEYS.containsKey(sc.get("facility_id").asString()))errors.add("official facility: unknown mapping");
        equal(errors,r.get("plan").get("facility").get("facility_id"),sc.get("facility_id"),"facility snapshot");
        LocalDate start=LocalDate.parse(ps.get("requested_start_date").asString()),end=LocalDate.parse(ps.get("requested_end_date").asString());
        equal(errors,ps.get("requested_start_date"),sc.get("start_date"),"requested start");
        equal(errors,ps.get("requested_end_date"),sc.get("end_date"),"requested end");
        if(end.isBefore(start)) {errors.add("period: reversed dates");return;}
        BigDecimal before=BigDecimal.ZERO,after=BigDecimal.ZERO;
        List<String> days=new ArrayList<>();int previous=0;
        var schedule=sc.get("operating_schedule");
        var dows=new HashSet<String>();schedule.get("days_of_week").forEach(n->dows.add(n.asString()));
        var closed=new HashSet<String>();schedule.get("closed_dates").forEach(n->closed.add(n.asString()));
        for(var weekly:r.get("weekly_predictions")) {
            var week=weekly.get("week");
            if(!week.get("window_index").canConvertToInt()) {errors.add("window index: out of range");continue;}
            int index=week.get("window_index").intValue();
            LocalDate a=start.plusDays(7L*(index-1)),b=a.plusDays(6).isAfter(end)?end:a.plusDays(6);
            if(index<=previous || a.isAfter(end))errors.add("windows: wrong order/range");previous=index;
            if(!a.toString().equals(week.get("start_date").asString()) || !b.toString().equals(week.get("end_date").asString()))errors.add("window: not request-relative seven days");
            equal(errors,week.get("start_date"),week.get("overlap_start_date"),"window overlap start");
            equal(errors,week.get("end_date"),week.get("overlap_end_date"),"window overlap end");
            String previousDay="";
            for(var value:week.get("program_operating_days")) {
                String day=value.asString();LocalDate date=LocalDate.parse(day);
                if(date.isBefore(a) || date.isAfter(b) || day.compareTo(previousDay)<=0 || closed.contains(day)
                        || !dows.contains(date.getDayOfWeek().name().substring(0,3)))errors.add("operating days: outside request window/schedule");
                previousDay=day;days.add(day);
            }
            BigDecimal base=weekly.get("baseline").decimalValue(),point=weekly.get("with_program").get("estimate").decimalValue();
            before=before.add(base);after=after.add(point);comparison(errors,weekly.get("comparison"),base,point);
        }
        number(errors,ps.get("baseline_total"),before,"Before window sum");number(errors,ps.get("with_program_total"),after,"After window sum");
        number(errors,r.get("baseline").get("period_total"),before,"Before period total");
        if(ps.get("week_count").intValue()!=r.get("weekly_predictions").size())errors.add("period: window count");
        if(!days.isEmpty()) {
            if(!days.getFirst().equals(ps.get("aggregated_start_date").asString()) || !days.getLast().equals(ps.get("aggregated_end_date").asString()))errors.add("period: actual operating-day bounds");
        }
        comparison(errors,r.get("comparison"),before,after);
        JsonNode lo=ps.get("lower"),hi=ps.get("upper");
        if(lo.isNull()!=hi.isNull())errors.add("period interval: incomplete bounds");
        else if(lo.isNull()) {if(ps.get("interval_reason_code").isNull() || ps.get("interval_reason_code").asString().isBlank())errors.add("period interval: missing unavailable reason");}
        else if(lo.decimalValue().compareTo(after)>0 || hi.decimalValue().compareTo(after)<0)errors.add("period interval: estimate outside bounds");
        var disclosures=new java.util.HashMap<String,JsonNode>();
        for(var input:r.get("input_application"))if(disclosures.put(input.get("field").asString(),input)!=null)errors.add("input_application: duplicate field");
        for(String field:List.of("operating_schedule","program_name","description")) {
            var input=disclosures.get(field);String status=field.equals("operating_schedule")?"PARTIALLY_APPLIED":"STORED";
            if(input==null || !status.equals(input.get("status").asString()) || input.get("reason_code").isNull())errors.add("input_application: missing nonapplication disclosure");
            else if(field.equals("operating_schedule") && !"DAILY_GRAIN_ONLY".equals(input.get("reason_code").asString()))errors.add("operating_schedule: missing daily grain disclosure");
        }
        var codes=new HashSet<String>();for(var issue:r.get("limitations"))codes.add(issue.get("code").asString());
        if(!codes.containsAll(List.of("NOT_CAUSAL","MODEL_CONDITIONAL_DIFFERENCE","MODEL_VALIDATION_NOT_INDEPENDENTLY_VERIFIED","DAILY_GRAIN_ONLY")))errors.add("limitations: missing required notice");
    }
    private static void comparison(List<String> e,JsonNode c,BigDecimal b,BigDecimal a) {
        number(e,c.get("absolute_change"),a.subtract(b),"absolute change");
        if(b.signum()==0) {if(!c.get("percent_change").isNull() || !"ZERO_BASELINE".equals(c.get("reason_code").asString()))e.add("zero Before: invalid percent/reason");}
        else number(e,c.get("percent_change"),a.subtract(b).multiply(BigDecimal.valueOf(100)).divide(b,2,RoundingMode.HALF_UP),"percent change");
    }
    private static void number(List<String> e,JsonNode n,BigDecimal value,String field) {if(n.isNull() || n.decimalValue().compareTo(value)!=0)e.add(field+": mismatch");}
    private static void equal(List<String> e,JsonNode a,JsonNode b,String field) {if(!a.equals(b))e.add(field+": mismatch");}
}
