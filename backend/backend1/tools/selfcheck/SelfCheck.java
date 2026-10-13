import com.whatif.aiclient.api.*;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.aiclient.stub.*;
import com.whatif.common.DataMode;
import com.whatif.common.hash.Sha256CanonicalHasher;
import com.whatif.facility.stub.InMemoryFacilityCatalogGateway;
import com.whatif.scenario.api.ValidationOutcome;
import com.whatif.scenario.model.ScenarioInput;
import com.whatif.scenario.stub.BasicScenarioValidator;
import java.nio.file.*; import java.time.LocalDate; import java.util.*;

public class SelfCheck {
  // tiny JSON parser for fixtures (test only)
  static int i; static String s;
  static Object parse(String t){ s=t; i=0; Object v=val(); return v; }
  static void ws(){ while(i<s.length() && Character.isWhitespace(s.charAt(i))) i++; }
  static Object val(){ ws(); char c=s.charAt(i);
    if(c=='{'){ i++; Map<String,Object> m=new LinkedHashMap<>(); ws(); if(s.charAt(i)=='}'){i++;return m;}
      while(true){ ws(); String k=(String)val(); ws(); i++; m.put(k,val()); ws(); if(s.charAt(i++)=='}') return m; } }
    if(c=='['){ i++; List<Object> l=new ArrayList<>(); ws(); if(s.charAt(i)==']'){i++;return l;}
      while(true){ l.add(val()); ws(); if(s.charAt(i++)==']') return l; } }
    if(c=='"'){ i++; StringBuilder b=new StringBuilder(); while(s.charAt(i)!='"'){ char d=s.charAt(i++); if(d=='\\'){ char e=s.charAt(i++); if(e=='u'){ b.append((char)Integer.parseInt(s.substring(i,i+4),16)); i+=4;} else b.append(switch(e){case 'n'->'\n';case 't'->'\t';case 'r'->'\r';default->e;}); } else b.append(d);} i++; return b.toString(); }
    if(s.startsWith("true",i)){i+=4;return true;} if(s.startsWith("false",i)){i+=5;return false;} if(s.startsWith("null",i)){i+=4;return null;}
    int st=i; while(i<s.length() && "+-0123456789.eE".indexOf(s.charAt(i))>=0) i++; String n=s.substring(st,i);
    return (n.contains(".")||n.contains("e")||n.contains("E")) ? (Object)Double.valueOf(n) : (Object)Long.valueOf(n); }
  static Map<String,Object> read(String f) throws Exception { return (Map<String,Object>)parse(Files.readString(Path.of(System.getenv("EX"), f))); }
  static void check(boolean b, String m){ if(!b) throw new AssertionError(m); System.out.println("PASS "+m); }

  public static void main(String[] a) throws Exception {
    var hasher=new Sha256CanonicalHasher();
    Map<String,Object> req=read("06_simulation_request.json");
    String canon=hasher.canonicalJson(req);
    check(canon.equals(Files.readString(Path.of(System.getenv("EX"),"py_canon.txt"))), "canonical JSON equals Python json.dumps(sort_keys, separators) for examples/06");
    check(hasher.sha256Hex(req).equals(Files.readString(Path.of(System.getenv("EX"),"py_sha.txt"))), "SHA-256 equals Python for examples/06");

    check(new InMemoryFacilityCatalogGateway().findById("FAC_DEMO_001").get().supported(), "gateway returns FAC_DEMO_001 supported");
    check(new InMemoryFacilityCatalogGateway().findById("NOPE").isEmpty(), "gateway empty for unknown facility (→404)");

    var val=new BasicScenarioValidator();
    var sch=new ScenarioInput.Schedule(List.of("SUN","SAT"),"14:00","20:00",null);
    var in=new ScenarioInput(" 주말 미디어아트 특별전 ","EXHIBITION","주말 오후 실내에서 진행하는 미디어아트 전시","FAC_DEMO_001","2026-11-16","2026-11-29",sch,
        new ScenarioInput.FeeInput("PAID",5000L,null,"PER_PERSON"),"INDOOR",new ScenarioInput.TargetAudienceInput(List.of("30S","20S"),null),null,null,null);
    ValidationOutcome o=val.validate(in);
    check(o.isBusinessValid(), "examples/06-equivalent input is valid");
    Map<String,Object> job=read("14_internal_job_request.json");
    check(o.normalized().toJsonTree().equals(job.get("simulation_request")), "normalized scenario == examples/14 simulation_request (trim, day/age sort, closed_dates=[])");
    check(o.operatingDays().toString().equals("[2026-11-21, 2026-11-22, 2026-11-28, 2026-11-29]"), "operating days");
    var in27=new ScenarioInput("휴무일 지정 예시","EXHIBITION","x","FAC_DEMO_001","2026-11-16","2026-11-29",new ScenarioInput.Schedule(List.of("SAT","SUN"),"14:00","20:00",List.of("2026-11-22","2026-11-18","2026-12-01")),null,null,null,null,null,null);
    var o27=val.validate(in27);
    check(o27.businessIssues().stream().anyMatch(x->x.code().equals("CLOSED_DATE_OUT_OF_PERIOD")), "closed date outside period → business issue");
    check(o27.warnings().stream().anyMatch(x->x.code().equals("CLOSED_DATE_NOT_OPERATING_DAY")), "closed date on non-operating weekday → warning");
    check(o27.normalized().operatingSchedule().closedDates().equals(List.of(LocalDate.parse("2026-11-22"))), "normalized closed_dates keeps only effective date");
    check(!o27.operatingDays().contains(LocalDate.parse("2026-11-22")), "closed date excluded from operating days");
    var bad=val.validate(new ScenarioInput("x","WRONG","x","F","2026-11-31","2026-11-29",new ScenarioInput.Schedule(List.of("SAT","SAT"),"25:00","20:00",null),null,null,null,null,"P",null));
    check(bad.hasFormatErrors() && bad.formatErrors().size()>=4, "format errors → 400 ("+bad.formatErrors().size()+")");
    var rev=val.validate(new ScenarioInput("x","EXHIBITION","x","F","2026-11-29","2026-11-16",sch,new ScenarioInput.FeeInput("FREE",1000L,null,null),null,null,null,null,null));
    check(rev.businessIssues().stream().map(x->x.code()).toList().containsAll(List.of("INVALID_DATE_RANGE","FREE_WITH_AMOUNT")), "date reversed + FREE with amount → business issues");

    Map<String,Object> r17=read("17_internal_job_result.json");
    var ex=new ExpectedRun("SIM_DEMO_001","JOB_DEMO_001",LocalDate.parse("2026-10-14"),DataMode.MOCK,"mock_fixture_1.3","mock_20261014_v1",List.of("mock_fallback_1.3"),o.normalized());
    var rv=new EnvelopeAiResultValidator();
    var jr=new AiDtos.JobResult("JOB_DEMO_001","SIM_DEMO_001","COMPLETED",DataMode.MOCK,LocalDate.parse("2026-10-14"),(Map<String,Object>)r17.get("prediction"));
    check(rv.check(ex,jr).ok(), "result validator accepts examples/17 "+rv.check(ex,jr).violations());
    Map<String,Object> r26=read("26_internal_job_result_fallback.json");
    check(rv.check(ex,new AiDtos.JobResult("JOB_DEMO_001","SIM_DEMO_001","FALLBACK",DataMode.MOCK,LocalDate.parse("2026-10-14"),(Map<String,Object>)r26.get("prediction"))).ok(), "result validator accepts examples/26 FALLBACK");
    Map<String,Object> p25=read("25_result_before_unavailable.json");
    check(rv.check(ex,new AiDtos.JobResult("JOB_DEMO_001","SIM_DEMO_001","COMPLETED",DataMode.MOCK,LocalDate.parse("2026-10-14"),p25)).ok(), "result validator accepts examples/25 Before unavailable");
    Map<String,Object> badP=(Map<String,Object>)parse(Files.readString(Path.of(System.getenv("EX"),"17_internal_job_result.json")));
    var runs=(List<Map<String,Object>>)((Map<String,Object>)badP.get("prediction")).get("scenario_runs"); runs.get(1).put("model_version","other");
    check(!rv.check(ex,new AiDtos.JobResult("JOB_DEMO_001","SIM_DEMO_001","COMPLETED",DataMode.MOCK,LocalDate.parse("2026-10-14"),(Map<String,Object>)badP.get("prediction"))).ok(), "result validator rejects Before from different model");
    check(!rv.check(ex,new AiDtos.JobResult("JOB_X","SIM_DEMO_001","COMPLETED",DataMode.MOCK,LocalDate.parse("2026-10-14"),(Map<String,Object>)r17.get("prediction"))).ok(), "result validator rejects wrong ai_job_id");

    var cli=new FixtureInternalAiClient(()->(Map<String,Object>)r17.get("prediction"));
    var acc1=cli.createJob(new AiDtos.JobRequest("SIM_A",LocalDate.parse("2026-10-14"),"mock_20261014_v1","mock_fixture_1.3",DataMode.MOCK,o.normalized(),List.of()),"req-1");
    var acc2=cli.createJob(new AiDtos.JobRequest("SIM_A",LocalDate.parse("2026-10-14"),"mock_20261014_v1","mock_fixture_1.3",DataMode.MOCK,o.normalized(),List.of()),"req-2");
    check(acc1.aiJobId().equals(acc2.aiJobId()), "fixture client: same simulation_id → same ai_job_id");
    System.out.println("ALL PASS");
  }
}
