package com.whatif.aiclient.model;

import com.whatif.scenario.model.AiOptions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import java.util.*;

/** Separate reviewed extension contract. Never publishes raw persona attributes, weights, IDs or evidence. */
public final class PythonAiExtensions {
 public static final String VERSION="python-ai-extensions.1";
 public static final String DISCLAIMER="본 인터뷰는 AI가 생성한 가상 응답이며, 실제 이용자를 대상으로 실시한 설문조사가 아닙니다.";
 private static final JsonMapper JSON=JsonMapper.builder().build();
 /**
  * segments.sample_quality=LOW (LG sex/age sample under 2,000): every value built on that sample is withheld, never shown as
  * "reference": segments, simulation.target_audience, and the "목표층" variants of goal_probability, recommended_plan (L2) and
  * best_windows, duration_options (L1, PythonAiInsights.extract). Total-visitor variants stay.
  */
 public static final String WITHHELD_LOW_SAMPLE="WITHHELD_LOW_SAMPLE";
 /** Same values as backend2 LgInsightPublication TARGET_GOAL / targetWindows / targetDuration. */
 static final String TARGET_GOAL="목표층 인원",TARGET_OBJECTIVE="target";
 private static final Set<String> LOW_SAMPLE_KEYS=Set.of("segments","simulation.target_audience","goal_probability","recommended_plan");
 private static final List<String> KEYS=List.of("interview","goal_probability","simulation.target_audience","recommended_plan","decision_card","segments","simulation.lgu_insights","adopted"); // adopted: 채택안(2026-11-27) 기능 블록, 값 검사 후 전달
 private PythonAiExtensions(){}
 /** Without the public L1 blocks and forecast date the decision card cannot be cross-checked: it stays withheld. */
 public static ObjectNode extract(JsonNode result,AiOptions options){return extract(result,options,null,null);}
 /**
  * @param publicInsightBlocks L1 blocks of the same result that already passed their allowlists (cross-check source)
  * @param referenceDate       forecast date (a best-window suggestion before it is withheld)
  */
 public static ObjectNode extract(JsonNode result,AiOptions options,JsonNode publicInsightBlocks,java.time.LocalDate referenceDate){
  var out=JSON.createObjectNode();out.put("contract_version",VERSION);out.put("independently_verified",false);out.put("interview_disclaimer",DISCLAIMER);
  var request=out.putObject("request");request.put("interview",Boolean.TRUE.equals(options.interview()));
  if(Boolean.TRUE.equals(options.interview()))request.put("n_personas",options.nPersonas()==null?8:options.nPersonas());
  if(options.goalVisitors()!=null)request.put("goal_visitors",options.goalVisitors());
  var blocks=out.putObject("blocks");var availability=out.putObject("availability");
  for(String key:KEYS){
   if(key.equals("decision_card")){availability.put(key,"WITHHELD_UNREVIEWED_FREE_TEXT");continue;}
   if(key.equals("goal_probability")&&options.goalVisitors()==null){availability.put(key,"NOT_REQUESTED");continue;}
   var raw=key.startsWith("simulation.")?result.path("simulation").path(key.substring(11)):result.path(key);
   if(key.equals("interview")&&!Boolean.TRUE.equals(options.interview()))raw=JSON.createObjectNode().put("status","DISABLED").put("reason_code","NOT_REQUESTED");
   if(key.equals("interview")&&(raw.isMissingNode()||raw.isNull()))raw=JSON.createObjectNode().put("status","UNAVAILABLE").put("reason_code","LLM_NOT_CONFIGURED");
   if(raw.isMissingNode()||raw.isNull()){availability.put(key,"NOT_RETURNED_OR_NOT_CALCULABLE");continue;}
   if(key.equals("segments")&&lowSample(raw)){availability.put(key,WITHHELD_LOW_SAMPLE);continue;}
   try{var value=project(key,raw);if(key.equals("goal_probability")&&value.path("goal").asLong()!=options.goalVisitors())bad();if(key.equals("interview")&&value.path("status").asString().equals("COMPLETED")&&value.path("n_personas").asInt()!=(options.nPersonas()==null?8:options.nPersonas()))bad();blocks.set(key,value);availability.put(key,"PROVIDED_ALLOWLISTED_FIELDS_ONLY");}
   catch(RuntimeException invalid){availability.put(key,"WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE");}
  }
  // target_audience is built on the same LG sex/age composition: withheld with segments (KEYS order puts it first).
  boolean low=WITHHELD_LOW_SAMPLE.equals(availability.path("segments").asString());
  if(low){
   withholdLow(blocks,availability,"simulation.target_audience");
   if(targetGoal(blocks.path("goal_probability")))withholdLow(blocks,availability,"goal_probability");
   // plan with a "목표층" goal: dates/extension were chosen on target numbers -> whole block; total-visitor goal: only target fields
   if(blocks.path("recommended_plan").isObject()){if(targetPlan(result))withholdLow(blocks,availability,"recommended_plan");else stripTarget((ObjectNode)blocks.get("recommended_plan"));}
  }
  // decision_card: only rows whose every number equals an already-public block value (DecisionCardProjection).
  if(publicInsightBlocks!=null&&referenceDate!=null){
   var card=DecisionCardProjection.project(result.path("decision_card"),merged(publicInsightBlocks,blocks),referenceDate,low);
   if(card!=null){blocks.set("decision_card",card);availability.put("decision_card","PROVIDED_ALLOWLISTED_FIELDS_ONLY");}
  }
  return out;
 }
 private static ObjectNode project(String key,JsonNode raw){
  var o=JSON.createObjectNode();
  switch(key){
   case "interview"->{
    String status=raw.path("status").asString();
    if(!status.equals("COMPLETED")||!raw.path("meaningful").asBoolean()){
     o.put("status",status.equals("DISABLED")?"DISABLED":"UNAVAILABLE");
     String reason=raw.path("reason_code").asString();if(!Set.of("NOT_REQUESTED","LLM_NOT_CONFIGURED","MOCK_PROVIDER","PROVIDER_UNAVAILABLE","INTERVIEW_TIMEOUT","INVALID_INTERVIEW_RESULT","AUTH_FAILED","BILLING_LIMIT","RATE_LIMIT","PROVIDER_SERVER_ERROR","INTERVIEW_COUNT_MISMATCH","BUDGET_LIMIT","BUDGET_UNAVAILABLE","INTERVIEW_ALREADY_DISPATCHED","INTERVIEW_REQUEST_CONFLICT","INTERVIEW_BUSY","INTERVIEW_QUALITY_REJECTED").contains(reason))reason=status.equals("COMPLETED")?"MOCK_PROVIDER":"PROVIDER_UNAVAILABLE";
     o.put("reason_code",reason);o.put("meaningful",false);o.put("n_personas",0);o.putArray("answers");o.putObject("summary");break;
    }
    String provider=text(raw,"provider",100);if(!provider.matches("local:[A-Za-z0-9._:/-]{1,80}|openai:(?:gpt-6-luna|gpt-6\\.1-terra)|gemini:gemini-[A-Za-z0-9._-]{1,60}"))bad(); // 채택안: 기본 Gemini
    o.put("status","COMPLETED");o.put("meaningful",true);o.put("provider",provider);integer(raw,o,"n_personas",4,24);
    if(provider.startsWith("openai:")&&raw.has("data_basis")){choice(raw,o,"data_basis",Set.of("SYNTHETIC_PERSONAS_MINIMAL_PROGRAM"));} // Python interview via OpenAI (approved 2026-11-24) carries no data_basis; the backend minimal mode keeps its label check
    var answers=o.putArray("answers");var source=raw.path("answers");if(!source.isArray()||source.size()!=o.path("n_personas").asInt())bad();
    for(var a:source){var row=answers.addObject();integer(a,row,"interest",1,5);choice(a,row,"intent",Set.of("가겠다","잘 모르겠다","안 가겠다"));
     for(String k:List.of("barrier","channel","comment","would_change_mind"))if(a.has(k))row.put(k,text(a,k,600));
     String age=a.path("age").asString(""),sex=a.path("sex").asString(""); // 채택안 v5(2026-11-28): 응답자 카드용 가상 인물 연령대·성별(정해진 값만, 거주지는 내지 않음)
     if(Set.of("20대 미만","20대","30대","40대","50대","60대 이상").contains(age))row.put("age",age);if(Set.of("남성","여성").contains(sex))row.put("sex",sex);}
    var summary=o.putObject("summary");var s=raw.path("summary");
    if(s.has("interest_mean"))number(s,summary,"interest_mean",0,5);
    for(String k:List.of("intent_pct","barrier_pct","channel_pct")){var src=s.path(k);if(!src.isObject())continue;var dst=summary.putObject(k);if(src.size()>20)bad();for(var entry:src.properties()){safe(entry.getKey(),80);if(!entry.getValue().isNumber())bad();double v=entry.getValue().doubleValue();if(!Double.isFinite(v)||v<0||v>100)bad();dst.set(entry.getKey(),entry.getValue());}}
    if(s.path("quotes").isArray()){var quotes=summary.putArray("quotes");int i=0;for(var q:s.path("quotes")){if(++i>5)break;quotes.add(q.isString()?safe(q.asString(),600):text(q,"text",600));}}
   }
   case "goal_probability"->{integer(raw,o,"goal",1,1_000_000_000);choice(raw,o,"what",Set.of("총 관람객","목표층 인원","전시 참여자"));number(raw,o,"predicted",0,1e12);number(raw,o,"probability_pct",0,100);choice(raw,o,"reading",Set.of("달성 가능성 높음","반반","달성 어려움"));}
   case "simulation.target_audience"->{o.put("label",text(raw,"label",80));for(String k:List.of("share_pct","baseline","with_program"))number(raw,o,k,0,k.equals("share_pct")?100:1e12);
    var w=raw.path("visitor_weighted");if(w.isObject()){var p=o.putObject("visitor_weighted");for(String k:List.of("share_pct","baseline","with_program"))number(w,p,k,0,k.equals("share_pct")?100:1e12);}}
   case "segments"->{choice(raw,o,"sample_quality",Set.of("OK")); // LOW never reaches here (withheld in extract); sample_note is never published
    for(String k:List.of("top","all")){var rows=raw.path(k);if(!rows.isArray()||rows.size()>12)bad();var dst=o.putArray(k);for(var row:rows){var v=dst.addObject();String label=text(row,"segment",40);if(!label.matches("(?:20대 미만|20대|30대|40대|50대|60대 이상) (?:남성|여성)"))bad();v.put("segment",label);number(row,v,"expected_visitor_share_pct",0,100);number(row,v,"lg_presence_share_pct",0,100);if(row.has("vs_facility_year_pp"))number(row,v,"vs_facility_year_pp",-100,100);}}} // v5.1: 같은 시설 1년 평균 대비 %p(선택)
   case "simulation.lgu_insights"->{var catchment=o.putObject("catchment");var src=raw.path("catchment");for(String k:List.of("seoul_share_pct","outside_seoul_share_pct","same_name_district_unknown_city_pct"))if(src.has(k))number(src,catchment,k,0,100);
    if(raw.path("signal_quality").isObject()){var quality=o.putObject("signal_quality");choice(raw.path("signal_quality"),quality,"level",Set.of("HIGH","LOW"));}
    if(raw.path("promotion_gaps").isObject()){var gaps=o.putObject("promotion_gaps");for(String name:List.of("under_reached","strong_areas")){var values=raw.path("promotion_gaps").path(name);if(!values.isArray()||values.size()>25)bad();var list=gaps.putArray(name);for(var value:values){var item=list.addObject();String district=text(value,"district",30);if(!district.matches("[가-힣]{1,12}[구시군](?:\\(동명 구·시도 불명\\))?"))bad();item.put("district",district);number(value,item,"this_pct",0,100);number(value,item,"same_type_avg_pct",0,100);number(value,item,"index",0,1e6);}}}
    var rows=src.path("top_districts");if(!rows.isArray()||rows.size()>25)bad();var dst=catchment.putArray("top_districts");for(var row:rows){String district=text(row,"district",30);if(!district.matches("[가-힣]{1,12}[구시군](?:\\(동명 구·시도 불명\\))?"))bad();var v=dst.addObject();v.put("district",district);number(row,v,"share_pct",0,100);}}
   case "recommended_plan"->{String status=text(raw,"status",30);choice(raw,o,"status",Set.of("COMPLETED","NOT_AVAILABLE"));if(!status.equals("COMPLETED"))break;choice(raw,o,"tier",Set.of("A"));integer(raw,o,"adopted_changes",0,20);
    String verdict=text(raw,"verdict",100);if(!verdict.matches("현재안 유지 권장\\(검증 기준을 넘는 개선 없음\\)|[0-9]{1,2}개 항목 조정 권장"))bad();o.put("verdict",verdict);
    var rp=raw.path("recommended_plan");var p=o.putObject("recommended_plan");for(String k:List.of("start_date","end_date")){String d=text(rp,k,10);java.time.LocalDate.parse(d);p.put(k,d);}integer(rp,p,"operating_days",0,366);
    if(raw.has("lg_comparison")){
     var comparison=raw.get("lg_comparison");var lg=o.putObject("lg_comparison");
     for(String k:List.of("start_date","end_date"))lg.put(k,java.time.LocalDate.parse(text(comparison,k,10)).toString());
     for(String k:List.of("current_pct","alternative_pct"))number(comparison,lg,k,0,100);
    }
    var res=o.putObject("result");for(String k:List.of("current","recommended")){var src=raw.path("result").path(k);var dst=res.putObject(k);for(String f:List.of("visitors","participants","operating_days","target_visitors","goal_probability_pct"))if(src.has(f)&&!src.get(f).isNull())number(src,dst,f,0,f.equals("goal_probability_pct")?100:1e12);}for(String k:List.of("visitors_change_pct","target_change_pct"))if(raw.path("result").has(k)&&!raw.path("result").get(k).isNull())number(raw.path("result"),res,k,-1e12,1e12);
   }
   case "adopted"->copyAdopted(raw,o);
   default->bad();
  }return o;
 }
 /** adopted: Python result.adopted (version adopted-2026-11-27). Free shape, so every value is re-checked: keys from a fixed character set,
  *  strings through safe() (no URL·e-mail·path·phone·key), finite numbers, depth ≤ 6, arrays ≤ 60, objects ≤ 40 keys, 4,000 values. */
 private static final java.util.regex.Pattern ADOPTED_KEY=java.util.regex.Pattern.compile("[A-Za-z0-9_가-힣·()~ %+./-]{1,40}");
 private static void copyAdopted(JsonNode raw,ObjectNode o){
  if(!raw.isObject()||!"adopted-2026-11-27".equals(raw.path("version").asString("")))bad();int[] budget={4000};
  for(var e:raw.properties())putAdopted(o,adoptedKey(e.getKey()),e.getValue(),1,budget);
 }
 private static String adoptedKey(String k){if(k==null||!ADOPTED_KEY.matcher(k).matches())bad();return k;}
 private static void putAdopted(ObjectNode parent,String key,JsonNode v,int depth,int[] budget){
  if(--budget[0]<0||depth>6)bad();
  if(v.isNull())parent.putNull(key);else if(v.isBoolean())parent.put(key,v.asBoolean());
  else if(v.isNumber()){if(!Double.isFinite(v.doubleValue()))bad();parent.set(key,v);}
  else if(v.isString())parent.put(key,safe(v.asString(),800));
  else if(v.isArray()){if(v.size()>60)bad();var a=parent.putArray(key);for(var x:v)addAdopted(a,x,depth+1,budget);}
  else if(v.isObject()){if(v.size()>40)bad();var ob=parent.putObject(key);for(var e:v.properties())putAdopted(ob,adoptedKey(e.getKey()),e.getValue(),depth+1,budget);}
  else bad();
 }
 private static void addAdopted(tools.jackson.databind.node.ArrayNode parent,JsonNode v,int depth,int[] budget){
  if(--budget[0]<0||depth>6)bad();
  if(v.isNull())parent.addNull();else if(v.isBoolean())parent.add(v.asBoolean());
  else if(v.isNumber()){if(!Double.isFinite(v.doubleValue()))bad();parent.add(v);}
  else if(v.isString())parent.add(safe(v.asString(),800));
  else if(v.isArray()){if(v.size()>60)bad();var a=parent.addArray();for(var x:v)addAdopted(a,x,depth+1,budget);}
  else if(v.isObject()){if(v.size()>40)bad();var ob=parent.addObject();for(var e:v.properties())putAdopted(ob,adoptedKey(e.getKey()),e.getValue(),depth+1,budget);}
  else bad();
 }
 /** L1 + L2 public blocks of one result (decision card cross-check source). */
 static ObjectNode merged(JsonNode insightBlocks,JsonNode extensionBlocks){
  var all=JSON.createObjectNode();
  if(insightBlocks!=null&&insightBlocks.isObject())insightBlocks.properties().forEach(e->all.set(e.getKey(),e.getValue()));
  if(extensionBlocks!=null&&extensionBlocks.isObject())extensionBlocks.properties().forEach(e->{if(!e.getKey().equals("decision_card"))all.set(e.getKey(),e.getValue());});
  return all;
 }
 public static void validateStored(JsonNode extension){validateStored(extension,null);}
 /** @param insightBlocks stored L1 blocks of the same result; required only when a decision card is stored */
 public static void validateStored(JsonNode extension,JsonNode insightBlocks){
  if(!extension.isObject()||!VERSION.equals(extension.path("contract_version").asString())||extension.path("independently_verified").asBoolean()||!DISCLAIMER.equals(extension.path("interview_disclaimer").asString()))bad();
  var req=extension.path("request");if(!req.path("interview").isBoolean())bad();
  boolean enabled=req.path("interview").asBoolean();Integer n=enabled?req.path("n_personas").asInt():null;Long goal=req.has("goal_visitors")?req.path("goal_visitors").asLong():null;
  if(enabled&&(n<4||n>24)||goal!=null&&(goal<1||goal>1_000_000_000L))bad();
  var source=JSON.createObjectNode();source.putObject("simulation");var blocks=extension.path("blocks");if(!blocks.isObject())bad();
  var av=extension.path("availability");if(!av.isObject()||!(av.size()==KEYS.size()||av.size()==KEYS.size()-1&&!av.has("adopted")))bad(); // adopted 이전에 저장된 결과도 그대로 읽음
  boolean low=WITHHELD_LOW_SAMPLE.equals(av.path("segments").asString());
  for(String k:LOW_SAMPLE_KEYS)if(!k.equals("segments")&&WITHHELD_LOW_SAMPLE.equals(av.path(k).asString())&&!low)bad();
  if(low&&(blocks.has("simulation.target_audience")||targetGoal(blocks.path("goal_probability"))||hasTarget(blocks.path("recommended_plan"))
    ||WITHHELD_LOW_SAMPLE.equals(av.path("goal_probability").asString())&&blocks.has("recommended_plan")))bad();
  var iv=blocks.path("interview");if(iv.isObject()){if(!enabled&&!iv.path("status").asString().equals("DISABLED")||enabled&&iv.path("status").asString().equals("DISABLED"))bad();if(iv.path("status").asString().equals("COMPLETED")&&iv.path("n_personas").asInt()!=n)bad();}
  if(blocks.has("goal_probability")&&(goal==null||blocks.path("goal_probability").path("goal").asLong()!=goal))bad();
  for(var entry:blocks.properties()){String k=entry.getKey();
   if(k.equals("decision_card")){if(insightBlocks==null||!DecisionCardProjection.validStored(entry.getValue(),merged(insightBlocks,blocks),low))bad();continue;}
   if(!KEYS.contains(k)||!JSON.readTree(project(k,entry.getValue()).toString()).equals(JSON.readTree(entry.getValue().toString())))bad();if(k.startsWith("simulation."))((ObjectNode)source.get("simulation")).set(k.substring(11),entry.getValue());else source.set(k,entry.getValue());}
  var expected=extract(source,new AiOptions(enabled,n,goal));expected.set("blocks",blocks);expected.set("availability",extension.path("availability"));
  for(String k:KEYS){if(k.equals("adopted")&&!av.has(k))continue;String reason=av.path(k).asString();if(blocks.has(k)){if(!reason.equals("PROVIDED_ALLOWLISTED_FIELDS_ONLY"))bad();}else if(!Set.of("WITHHELD_UNREVIEWED_FREE_TEXT","NOT_REQUESTED","NOT_RETURNED_OR_NOT_CALCULABLE","WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE").contains(reason)&&!(reason.equals(WITHHELD_LOW_SAMPLE)&&LOW_SAMPLE_KEYS.contains(k)))bad();}
  if(!JSON.readTree(expected.toString()).equals(JSON.readTree(extension.toString())))bad();
 }
 /** Stored-insight check of the L1 part (cross-layer: L1 reasons depend on the L2 segments reason). */
 public static void validateLowSampleInsights(JsonNode insight){
  boolean low=insightLowSample(insight);var b=insight.path("blocks");var a=insight.path("availability");
  boolean l1Target=false;for(String k:List.of("best_windows","duration_options"))if(WITHHELD_LOW_SAMPLE.equals(a.path(k).asString())){if(!low)bad();l1Target=true;}
  if(!low)return;
  if(targetWindows(b)||targetDuration(b))bad();
  if(l1Target&&insight.path("extensions").path("blocks").has("recommended_plan"))bad(); // L1 says the goal was "목표층": a plan must not remain
 }
 static boolean insightLowSample(JsonNode insight){return WITHHELD_LOW_SAMPLE.equals(insight.path("extensions").path("availability").path("segments").asString(""));}
 private static boolean targetWindows(JsonNode l1){return TARGET_OBJECTIVE.equals(l1.path("best_windows").path("objective").asString(""));}
 private static boolean targetDuration(JsonNode l1){return TARGET_GOAL.equals(l1.path("duration_options").path("what").asString(""));}
 private static boolean targetGoal(JsonNode goalProbability){return TARGET_GOAL.equals(goalProbability.path("what").asString(""));}
 /** Python recommend_a use_t (goal on 목표층) or a best_windows ranking on the target objective; read from the raw result. */
 private static boolean targetPlan(JsonNode result){return targetGoal(result.path("goal_probability"))||targetDuration(result)||targetWindows(result);}
 // lg_comparison (#34) = LG sex/age target-audience share of the current vs alternative dates: same LOW sample as target_visitors.
 private static boolean hasTarget(JsonNode plan){var r=plan.path("result");return plan.has("lg_comparison")||r.has("target_change_pct")||r.path("current").has("target_visitors")||r.path("recommended").has("target_visitors");}
 private static void stripTarget(ObjectNode plan){plan.remove("lg_comparison");if(!(plan.get("result") instanceof ObjectNode r))return;r.remove("target_change_pct");for(String side:List.of("current","recommended"))if(r.get(side) instanceof ObjectNode row)row.remove("target_visitors");}
 private static void withholdLow(ObjectNode blocks,ObjectNode availability,String key){if(blocks.remove(key)!=null)availability.put(key,WITHHELD_LOW_SAMPLE);}
 private static boolean lowSample(JsonNode segments){return segments.path("sample_quality").isString()&&"LOW".equals(segments.path("sample_quality").asString());}
 private static String safe(String s,int max){if(s==null||s.length()>max||s.matches("(?s).*(?:https?://|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}|[A-Za-z]:[\\\\/]|(?:010|011)[ -]?[0-9]{3,4}[ -]?[0-9]{4}|(?:sk-|ghp_)[A-Za-z0-9_-]{12,}).*"))bad();return s;}
 private static String text(JsonNode n,String k,int max){if(!n.path(k).isString())bad();return safe(n.get(k).asString(),max);}
 private static void choice(JsonNode n,ObjectNode o,String k,Set<String> allowed){String s=text(n,k,80);if(!allowed.contains(s))bad();o.put(k,s);}
 private static void integer(JsonNode n,ObjectNode o,String k,long min,long max){if(!n.path(k).isIntegralNumber()||!n.path(k).canConvertToLong())bad();long v=n.get(k).longValue();if(v<min||v>max)bad();o.put(k,v);}
 private static void number(JsonNode n,ObjectNode o,String k,double min,double max){var v=n.path(k);if(!v.isNumber()||!Double.isFinite(v.doubleValue())||v.doubleValue()<min||v.doubleValue()>max)bad();o.set(k,v);}
 private static void bad(){throw new IllegalArgumentException("Unreviewed Python extension shape");}
}
