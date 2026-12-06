package com.whatif.aiclient.http;

import com.whatif.aiclient.api.ExpectedRun;
import com.whatif.aiclient.model.OfficialFacilityMapping;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.scenario.model.NormalizedScenario;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.time.DayOfWeek;
import java.util.*;

/** Exact supported legacy grammar. No rounding repair, inferred predictions, or silent extra inputs. */
public final class PythonSimulateMapper {
    static final JsonMapper JSON=JsonMapper.builder().enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private PythonSimulateMapper(){}

    /** Why FINAL Python v3.2 cannot take this input: public error code, contract field (P01/P05 names) and a user-facing Korean message. */
    public record Refusal(ApiErrorCode code,String field,String message){}
    private static final class Refused extends RuntimeException{
        final Refusal refusal;
        Refused(Refusal refusal){super(refusal.message(),null,false,false);this.refusal=refusal;}
    }
    private static void refuse(ApiErrorCode code,String field,String message){throw new Refused(new Refusal(code,field,message));}
    private static void unsupported(String field,String message){refuse(ApiErrorCode.OUT_OF_SUPPORTED_RANGE,field,message);}

    /** Worker/HTTP path: unchanged behaviour, the refusal surfaces as a non-retryable, certain SyncFailure with the same code. */
    public static Map<String,Object> request(NormalizedScenario s){
        try{return build(s);}catch(Refused e){throw new SyncFailure(e.refusal.code(),false);}
    }
    /** P05/P06 precheck path: the same rules as {@link #request}, reported instead of thrown. Empty = Python can take it. */
    public static Optional<Refusal> refusal(NormalizedScenario s){
        try{build(s);return Optional.empty();}catch(Refused e){return Optional.of(e.refusal);}
    }
    /** Request key -> contract field, for the 1000-character limit. */
    private static final Map<String,String> TEXT_FIELD=Map.of("program_name","program_name","description","description",
            "closed","operating_schedule.closed_dates","goal","target_audience");
    private static Map<String,Object> build(NormalizedScenario s){
        if(s==null||!OfficialFacilityMapping.KEYS.containsKey(s.facilityId()))
            refuse(ApiErrorCode.UNSUPPORTED_FACILITY,"facility_id","이 시설은 실제 AI 모델(v3.2)의 예측 대상이 아닙니다.");
        // 채택안(2026-11-27): 예술의전당·세종문화회관·국립중앙박물관은 공연(PERFORMANCE)도 예측. 그 밖의 시설은 기존대로 전시만
        boolean adopted=OfficialFacilityMapping.VENUES.containsKey(s.facilityId());
        if(s.eventType()!=NormalizedScenario.EventType.EXHIBITION&&!(adopted&&(s.eventType()==NormalizedScenario.EventType.PERFORMANCE||s.eventType()==NormalizedScenario.EventType.EDUCATION)))
            unsupported("event_type",adopted?"AI 모델은 전시·공연·교육 프로그램만 예측합니다.":"실제 AI 모델(v3.2)은 전시(EXHIBITION) 프로그램만 예측합니다.");
        String genre=s.aiOptions()==null?null:s.aiOptions().genre();
        if(genre!=null&&(!adopted||!s.eventType().name().equals(OfficialFacilityMapping.GENRES.get(genre))))
            unsupported("ai_options.genre","기획안 유형과 맞지 않는 세부 유형입니다: "+genre);
        String venue=s.aiOptions()==null?null:s.aiOptions().venue();
        if(venue!=null&&!OfficialFacilityMapping.VENUES.getOrDefault(s.facilityId(),List.of()).contains(venue))
            unsupported("ai_options.venue","이 시설에 없는 홀입니다: "+venue);
        if(venue==null&&OfficialFacilityMapping.VENUE_REQUIRED.contains(s.facilityId()))
            unsupported("ai_options.venue","이 시설은 홀을 선택해야 예측할 수 있습니다.");
        if(!s.confirmedAttributes().isEmpty())
            unsupported("confirmed_attributes","실제 AI 모델(v3.2)은 설명 속성 선택을 사용하지 않습니다. 속성 없이 다시 시도해 주세요.");
        var body=new LinkedHashMap<String,Object>();
        body.put("facility",OfficialFacilityMapping.NAMES.get(s.facilityId()));
        body.put("period",s.startDate().toString().replace('-','.')+"~"+s.endDate().toString().replace('-','.'));
        String[] ko={"월요일","화요일","수요일","목요일","금요일","토요일","일요일"};
        var closed=new ArrayList<String>();
        for(var day:DayOfWeek.values())if(!s.operatingSchedule().daysOfWeek().contains(day))closed.add(ko[day.getValue()-1]);
        s.operatingSchedule().closedDates().forEach(d->closed.add(d.getYear()+"년 "+d.getMonthValue()+"월 "+d.getDayOfMonth()+"일"));
        body.put("closed",String.join(", ",closed));body.put("program_name",s.programName());body.put("description",s.description());
        if(s.fee()!=null){var f=s.fee();
            if(f.feeType()==NormalizedScenario.FeeType.FREE)body.put("fee","무료");
            else if(f.feeType()==NormalizedScenario.FeeType.PAID && f.feeBasis()==NormalizedScenario.FeeBasis.PER_PERSON
                    && f.adultFeeKrw()!=null && f.adultFeeKrw()>=0 && (f.childFeeKrw()==null||f.childFeeKrw()>=0))
                body.put("fee","1인당 성인 "+f.adultFeeKrw()+"원"+(f.childFeeKrw()==null?"":", 아동 "+f.childFeeKrw()+"원"));
            else unsupported("fee","실제 AI 모델(v3.2)은 무료 또는 1인당 정액 요금(성인·아동)만 입력받습니다.");
        }
        if(s.targetAudience()!=null){var t=s.targetAudience();var goal=new ArrayList<>(ageWords(t));
            String sex=sexWord(t);if(sex!=null)goal.add(sex);
            if(!goal.isEmpty())body.put("goal",String.join(" ",goal)); // nothing to say -> no goal, same as an omitted target
        }
        if(s.aiOptions()!=null&&s.aiOptions().goalVisitors()!=null)
            body.put("goal",(body.containsKey("goal")?body.get("goal")+" ":"")+String.format(java.util.Locale.ROOT,"%03d",s.aiOptions().goalVisitors())+"명");
        if(adopted){   // 채택안: 홀·행사 종류·운영 시간(오전/오후 판단). 기존 시설 요청은 그대로
            if(venue!=null)body.put("venue",venue);
            if(genre!=null)body.put("genre",genre);
            body.put("event_type",s.eventType().name());
            if(s.operatingSchedule().startTime()!=null&&s.operatingSchedule().endTime()!=null)
                body.put("time",s.operatingSchedule().startTime()+"~"+s.operatingSchedule().endTime());
        }
        body.put("interview",false); // Core prediction is always separate from optional interview execution.
        body.put("include_program_attendance",true);
        for(var e:body.entrySet())if(e.getValue() instanceof String text && text.length()>1000)
            unsupported(TEXT_FIELD.get(e.getKey()),"실제 AI 모델(v3.2)에 보낼 수 있는 길이(1000자)를 넘었습니다.");
        return Collections.unmodifiableMap(body);
    }

    /*
     * Target audience grammar of FINAL Python v3.2 (ai/prototype/src/whatif/pipeline/service.py parse_goal, commit 71c4adf):
     * "N0대" words are parsed, then 10대 -> "20대 미만" and 60대/70대 -> "60대 이상"; 여성/남성 -> sex FEMALE/MALE.
     * The echoed plan.target uses only the six bands below. Contract codes are F/M/ALL/UNSPECIFIED (P01, BasicScenarioValidator).
     */
    private static final Map<String,String> AGE_WORD=Map.of("UNDER_10","10대","10S","10대","20S","20대","30S","30대",
            "40S","40대","50S","50대","60S","60대","70_PLUS","60대");
    private static final Map<String,String> AGE_BAND=Map.of("10대","20대 미만","20대","20대","30대","30대","40대","40대","50대","50대","60대","60대 이상");
    private static final List<String> BANDS=List.of("20대 미만","20대","30대","40대","50대","60대 이상");
    private static final Map<String,String> SEX_WORD=Map.of("F","여성","M","남성");
    private static final Map<String,String> SEX_ECHO=Map.of("F","FEMALE","M","MALE");
    private static final Set<String> NO_SEX=Set.of("ALL","UNSPECIFIED");

    /** Distinct Korean age words in contract order; unknown codes are refused, never guessed. */
    private static List<String> ageWords(NormalizedScenario.TargetAudience t){
        var words=new LinkedHashSet<String>();
        for(String age:t.ageGroups()){String w=AGE_WORD.get(age);if(w==null)unsupported("target_audience.age_groups","지원하지 않는 연령 코드입니다: "+age);words.add(w);}
        return List.copyOf(words);
    }
    /** 여성/남성, or null when the input does not restrict gender (null, ALL, UNSPECIFIED). */
    private static String sexWord(NormalizedScenario.TargetAudience t){
        String g=t.gender();
        if(g==null||NO_SEX.contains(g))return null;
        String w=SEX_WORD.get(g);if(w==null)unsupported("target_audience.gender","지원하지 않는 성별 코드입니다: "+g);return w;
    }
    /** The plan.target Python must echo for what was sent (bands in Python order; sex FEMALE/MALE or null). */
    private static void checkTargetEcho(NormalizedScenario.TargetAudience t,JsonNode target){
        var sentBands=new HashSet<String>();for(String w:ageWords(t))sentBands.add(AGE_BAND.get(w));
        var expectedAges=BANDS.stream().filter(sentBands::contains).toList();
        var ages=target.path("ages");
        if(expectedAges.isEmpty()?!(ages.isMissingNode()||ages.isNull()):!JSON.valueToTree(expectedAges).equals(ages))invalid();
        String g=t.gender();String expectedSex=g==null?null:SEX_ECHO.get(g);
        var sex=target.path("sex");
        if(!Objects.equals(expectedSex,sex.isMissingNode()||sex.isNull()?null:sex.asString()))invalid();
    }
    @SuppressWarnings("unchecked")
    public static Map<String,Object> prediction(ExpectedRun ex,JsonNode root){
        var r=validatedResult(ex,root);
        return strictPrediction(ex,r);
    }
    public static Map<String,Object> compatibility(ExpectedRun ex,JsonNode root){
        return com.whatif.aiclient.model.PythonSyncCompatibility.reported(ex,validatedResult(ex,root));
    }
    /** 2026-11-29 POST /interview: interview-only responses carry no prediction, so only the envelope and the input echo (plan) are checked. */
    public static JsonNode interviewCompatibility(ExpectedRun ex,JsonNode root){
        return validatedResult(ex,root);
    }
    public static Map<String,Object> compatibilityWithInsights(ExpectedRun ex,JsonNode root){
        var result=validatedResult(ex,root);
        return com.whatif.aiclient.model.PythonAiInsights.attach(ex,result,com.whatif.aiclient.model.PythonSyncCompatibility.reported(ex,result));
    }
    private static JsonNode validatedResult(ExpectedRun ex,JsonNode root){
        if(!root.path("ok").asBoolean() || !"COMPLETED".equals(root.path("status").asString())
                || !"1.0".equals(root.path("api_version").asString()) || !"3.2".equals(root.path("model_version").asString()))invalid();
        var r=root.path("result");var plan=r.path("plan");var s=ex.scenario();
        if(!OfficialFacilityMapping.KEYS.get(s.facilityId()).equals(plan.path("facility").asString())
                || !s.startDate().toString().equals(plan.path("start_date").asString())
                || !s.endDate().toString().equals(plan.path("end_date").asString()))invalid();
        var schedule=s.toJsonTree().get("operating_schedule");var sc=JSON.valueToTree(schedule);
        if(!sc.get("days_of_week").equals(plan.get("days_of_week")) || !sc.get("closed_dates").equals(plan.get("closed_dates")))invalid();
        if(!Objects.equals(s.programName(),plan.path("program_name").asString())
                || (s.description()!=null&&!s.description().isEmpty()&&!s.description().equals(plan.path("description").asString())))invalid();
        var sent=request(s);
        if(sent.containsKey("fee")&&!sent.get("fee").equals(plan.path("fee_type").asString()))invalid();
        // Without a goal Python echoes its own default target, which says nothing about our input; only check what was sent.
        if(s.targetAudience()!=null&&sent.containsKey("goal"))checkTargetEcho(s.targetAudience(),plan.path("target"));
        return r;
    }
    @SuppressWarnings("unchecked")
    private static Map<String,Object> strictPrediction(ExpectedRun ex,JsonNode r){
        var s=ex.scenario();
        // Optional strict synthetic contract path retained; FINAL v3.2 uses explicit compatibility instead.
        var prediction=r.path("backend_prediction");
        if(!prediction.isObject() || !ex.forecastOrigin().toString().equals(r.path("forecast_origin").asString()))invalid();
        var summary=r.path("simulation").path("summary");var period=prediction.path("period_summary");
        if(!"COMPLETED".equals(r.path("simulation").path("status").asString())
                || !OfficialFacilityMapping.KEYS.get(s.facilityId()).equals(r.path("simulation").path("facility").path("id").asString()))invalid();
        sameNumber(summary.get("baseline_visitors"),period.get("baseline_total"));
        sameNumber(summary.get("with_program_visitors"),period.get("with_program_total"));
        sameNumber(summary.get("delta"),prediction.path("comparison").get("absolute_change"));
        sameNumber(summary.get("delta_pct"),prediction.path("comparison").get("percent_change"));
        var legacy=r.path("simulation").path("weekly");var weekly=prediction.path("weekly_predictions");
        if(!legacy.isArray()||!weekly.isArray()||legacy.size()!=weekly.size())invalid();
        for(int i=0;i<weekly.size();i++){
            sameNumber(legacy.get(i).get("baseline"),weekly.get(i).get("baseline"));
            sameNumber(legacy.get(i).get("with_program"),weekly.get(i).path("with_program").get("estimate"));
            var days=weekly.get(i).path("week").path("program_operating_days");
            if(!days.isArray()||days.isEmpty()||legacy.get(i).path("days").asInt()!=days.size()
                    || !days.get(0).asString().equals(legacy.get(i).path("start").asString())
                    || !days.get(days.size()-1).asString().equals(legacy.get(i).path("end").asString())
                    || legacy.get(i).path("week").asInt()!=weekly.get(i).path("week").path("window_index").asInt())invalid();
        }
        return JSON.convertValue(prediction,Map.class);
    }
    private static void sameNumber(JsonNode a,JsonNode b){
        if(a!=null&&b!=null&&a.isNull()&&b.isNull())return;
        if(a==null||b==null||!a.isNumber()||!b.isNumber()||a.decimalValue().compareTo(b.decimalValue())!=0)invalid();
    }
    static void invalid(){throw new SyncFailure(ApiErrorCode.AI_RESPONSE_INVALID,false);}
}
