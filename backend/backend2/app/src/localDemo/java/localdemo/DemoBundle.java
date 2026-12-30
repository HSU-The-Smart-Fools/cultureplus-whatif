package localdemo;

import com.whatif.aiclient.api.ExpectedRun;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.aiclient.model.OfficialFacilityMapping;
import com.whatif.common.*;
import com.whatif.scenario.model.NormalizedScenario;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;

/** Checks integrity and a DEMO test window only. Never creates or approves a REAL Manifest. */
public final class DemoBundle {
    static final JsonMapper JSON=JsonMapper.builder().enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION).enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public final String model,snapshot; public final LocalDate first,last;
    public final Map<String,OfficialFacilityMapping.Support> supports;
    private DemoBundle(String model,String snapshot,LocalDate first,LocalDate last,Map<String,OfficialFacilityMapping.Support> supports){this.model=model;this.snapshot=snapshot;this.first=first;this.last=last;this.supports=Map.copyOf(supports);}
    public static String sha(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
    public static void require(boolean ok,String reason){if(!ok)throw new IllegalStateException(reason);}
    public static DemoBundle load(Path ai,Path privateDir)throws Exception{
        byte[] bytes=Files.readAllBytes(privateDir.resolve("inventory.json")),policyBytes=Files.readAllBytes(privateDir.resolve("policy.json"));
        var inv=JSON.readTree(bytes);var policy=JSON.readTree(policyBytes);
        require("cultureplus-unverified-demo-1".equals(policy.path("format").asString()),"Not a demo policy");
        require(sha(bytes).equals(policy.path("inventory_sha256").asString()),"Inventory integrity");
        var files=inv.path("files");require(files.isArray()&&files.size()>=20&&files.size()<=200,"Invalid inventory");
        var seen=new HashSet<String>();for(var f:files){String rel=f.path("path").asString().replaceFirst("^ai/prototype/","");
            Path file=ai.resolve(rel).normalize();require(file.startsWith(ai)&&Files.isRegularFile(file)&&file.toRealPath().startsWith(ai.toRealPath())&&seen.add(rel),"Artifact path");
            require(sha(Files.readAllBytes(file)).equals(f.path("sha256").asString()),"Artifact integrity");
        }
        require(seen.containsAll(List.of("assets/models/models.pkl","assets/data/facility_daily.parquet","assets/data/programs.parquet","assets/data/calendar.parquet","assets/data/lgu_fst_joint.parquet","assets/data/lgu_monthly.parquet","assets/data/lgu_catchment.parquet","assets/data/lgu_dow.parquet")),"Required demo data missing");
        String digest=sha(Files.readAllBytes(ai.resolve("assets/models/models.pkl")));
        require(digest.equals(policy.path("model_sha256").asString()),"Model integrity");
        require("PROTOTYPE_2025_ZERO_VISITOR_GE_80_PERCENT".equals(policy.path("closure_method").asString()),"Closure provenance");
        LocalDate first=LocalDate.parse(policy.path("test_window_first").asString()),last=LocalDate.parse(policy.path("test_window_last").asString());require(!last.isBefore(first),"Demo window");
        String model="official_"+digest,snapshot="snapshot_"+sha((sha(bytes)+sha(policyBytes)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var supports=new LinkedHashMap<String,OfficialFacilityMapping.Support>();
        for(var f:policy.path("facilities")){String id=f.path("facility_id").asString();require(OfficialFacilityMapping.KEYS.containsKey(id)&&OfficialFacilityMapping.KEYS.get(id).equals(f.path("model_facility_key").asString()),"Facility mapping");
            var closed=new HashSet<DayOfWeek>();for(var day:f.path("closed_weekdays"))closed.add(DayOfWeek.valueOf(day.asString()));require(closed.size()<7,"Facility never open");
            require(supports.put(id,new OfficialFacilityMapping.Support(id,snapshot,model,first,last,closed,Set.of(),false))==null,"Duplicate facility");
        }require(!supports.isEmpty(),"No demo facilities");return new DemoBundle(model,snapshot,first,last,supports);
    }
    public AiDtos.ValidateResponse validate(AiDtos.ValidateRequest r){
        String code=null,field="simulation_request",message="";var s=r.simulationRequest();var support=s==null?null:supports.get(s.facilityId());
        if(support==null){code="UNSUPPORTED_FACILITY";field="facility_id";message="시연 대상 시설이 아닙니다.";}
        else if(r.dataMode()!=DataMode.REAL||r.forecastOrigin()==null||s.startDate()==null||s.endDate()==null||!s.startDate().isAfter(r.forecastOrigin())&&!(Boolean.getBoolean("whatif.demo.allow-past")&&OfficialFacilityMapping.VENUES.containsKey(s.facilityId()))||s.startDate().isBefore(first)||s.endDate().isAfter(last)||s.endDate().isBefore(s.startDate())){code="OUT_OF_SUPPORTED_RANGE";field="start_date";message="미래 날짜와 명시된 시연 시험 기간을 선택해 주세요.";}
        else if(java.time.temporal.ChronoUnit.DAYS.between(s.startDate(),s.endDate())+1<(OfficialFacilityMapping.VENUES.containsKey(s.facilityId())?1:7)||java.time.temporal.ChronoUnit.DAYS.between(s.startDate(),s.endDate())+1>182){code="OUT_OF_SUPPORTED_RANGE";field="end_date";message=OfficialFacilityMapping.VENUES.containsKey(s.facilityId())?"시험 기간은 1~182일이어야 합니다.":"시험 기간은 7~182일이어야 합니다.";}   // 채택안: 예술의전당·세종·국중박은 하루 공연도
        else if(s.operatingSchedule()==null||support.operatingDays(s.startDate(),s.endDate(),s.operatingSchedule()).isEmpty()){code="OUT_OF_SUPPORTED_RANGE";field="operating_schedule.days_of_week";message="시설 휴관일과 입력 휴무일을 제외한 운영일이 없습니다.";}
        var inputs=new ArrayList<AiDtos.InputApplication>();for(String name:List.of("facility_id","start_date","end_date","event_type","operating_schedule","program_name","description","fee","target_audience","indoor_outdoor","confirmed_attributes"))
            inputs.add(new AiDtos.InputApplication(name,name.equals("operating_schedule")?"PARTIALLY_APPLIED":List.of("facility_id","start_date","end_date","event_type").contains(name)?"APPLIED":"STORED",name.equals("operating_schedule")?"DAILY_GRAIN_ONLY":"UNVERIFIED_DEMO_PRECHECK_ONLY"));
        return new AiDtos.ValidateResponse(support!=null,code==null,snapshot,model,List.of(),inputs,List.of(),code==null?List.of():List.of(new Issue(code,message,field)),DataMode.REAL);
    }
    public void validatePrediction(ExpectedRun ex,Map<String,Object> p){com.whatif.aiclient.model.PythonSyncCompatibility.validate(ex,p,List.copyOf(supports.values()));}
}
