package com.whatif.wiring.real;

import com.whatif.aiclient.model.OfficialFacilityMapping;
import com.whatif.aiclient.model.OfficialFacilityMapping.Support;
import com.whatif.common.IndoorOutdoor;
import com.whatif.facility.api.FacilitySnapshot;
import com.whatif.facility.api.FacilityType;
import com.whatif.facility.catalog.Coverage;
import com.whatif.facility.catalog.FacilityRecord;
import com.whatif.facility.catalog.RealFacilityCatalog;
import com.whatif.scenario.model.NormalizedScenario;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Local trusted declaration + file-integrity checks, NOT model execution or accuracy certification. */
public final class RealAiManifest {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Set<String> MODEL_ROLES = Set.of("model_bundle", "model_code", "features", "baseline", "effect", "anchor", "cap");
    private static final Set<String> DATA_ROLES = Set.of("facility_daily", "programs", "calendar", "lg_audience");
    public record Capability(Support support, int minDays, int maxDays, int maxForecastDays, Set<DayOfWeek> weekdays) {
        public Capability { weekdays = Set.copyOf(weekdays); }
    }
    public record SourceCutoff(LocalDate observedThrough, OffsetDateTime availableAt) { }
    private final String modelVersion;
    private final String snapshotId;
    private final String featureSetVersion;
    private final List<FacilityRecord> facilities;
    private final Map<String, Capability> capabilities;
    private final LocalDate latestObserved;
    private final LocalDate latestAvailable;
    private final Map<String,SourceCutoff> sourceCutoffs;

    private RealAiManifest(String model, String snapshot, String features, List<FacilityRecord> facilities,
                           Map<String, Capability> capabilities, LocalDate observed, LocalDate available, Map<String,SourceCutoff> cutoffs) {
        this.modelVersion = model; this.snapshotId = snapshot;
        this.featureSetVersion = features;
        this.facilities = List.copyOf(facilities); this.capabilities = Map.copyOf(capabilities);
        this.latestObserved = observed; this.latestAvailable = available;
        this.sourceCutoffs = Map.copyOf(cutoffs);
    }
    public String modelVersion() { return modelVersion; }
    public String snapshotId() { return snapshotId; }
    public String featureSetVersion() { return featureSetVersion; }
    public List<FacilityRecord> facilities() { return facilities; }
    public Map<String, Capability> capabilities() { return capabilities; }
    public List<Support> supports() { return capabilities.values().stream().map(Capability::support).toList(); }

    public static RealAiManifest load(Path file) {
        try {
            if (!Files.isRegularFile(file) || Files.size(file) > 1024 * 1024) throw invalid("file missing or too large");
            Path root = file.toRealPath().getParent();
            JsonNode m = JSON.readTree(Files.readAllBytes(file));
            fields(m, "manifest_version", "contract_version", "data_mode", "approved", "model_version", "data_snapshot_id", "feature_set_version",
                    "target_definition", "artifacts", "source_cutoffs", "facilities");
            equal(text(m,"manifest_version"), "cultureplus-real-ai-1", "manifest version");
            equal(text(m,"contract_version"), "BAI-1.1.0", "contract version");
            equal(text(m,"data_mode"), "REAL", "data mode");
            if (!bool(m,"approved")) throw invalid("local approval required");
            JsonNode td=m.get("target_definition");
            fields(td,"target","unit","aggregation_unit");
            equal(text(td,"target"),"OFFICIAL_ATTENDANCE","target");
            equal(text(td,"unit"),"PERSONS","unit");
            equal(text(td,"aggregation_unit"),"REQUEST_RELATIVE_7_DAY_OPERATING_DAYS","aggregation");

            Map<String,String> hashes=new LinkedHashMap<>();
            for (JsonNode artifact : array(m,"artifacts")) {
                fields(artifact,"role","path","sha256");
                String role=text(artifact,"role"), digest=text(artifact,"sha256");
                if ((!MODEL_ROLES.contains(role) && !DATA_ROLES.contains(role)) || hashes.putIfAbsent(role,digest)!=null
                        || !digest.matches("[a-f0-9]{64}")) throw invalid("artifact role/hash");
                Path relative=Path.of(text(artifact,"path"));
                if (relative.isAbsolute()) throw invalid("artifact path must be relative");
                Path resolved=root.resolve(relative).normalize();
                if (!resolved.startsWith(root) || !Files.isRegularFile(resolved)
                        || !resolved.toRealPath().startsWith(root)) throw invalid("artifact outside manifest directory or missing");
                if (Files.size(resolved)==0 || !digest.equals(hash(resolved))) throw invalid("artifact integrity: "+role);
            }
            if (!hashes.keySet().containsAll(MODEL_ROLES) || !hashes.keySet().containsAll(DATA_ROLES)) throw invalid("required artifacts missing");
            String model=text(m,"model_version"), snapshot=text(m,"data_snapshot_id");
            equal(model,"official_"+bundleDigest(hashes,MODEL_ROLES),"model identity");
            String features=text(m,"feature_set_version");
            equal(features,"features_"+hashes.get("features"),"feature identity");
            equal(snapshot,"snapshot_"+snapshotDigest(m,hashes),"snapshot identity");
            LocalDate observed=LocalDate.MIN,available=LocalDate.MIN;
            Map<String,LocalDate> observedBySource=new LinkedHashMap<>();
            Map<String,SourceCutoff> cutoffRecords=new LinkedHashMap<>();
            Set<String> sources=new HashSet<>();
            for (JsonNode source:array(m,"source_cutoffs")) {
                fields(source,"source","observed_through","available_at","snapshot_id");
                if (!sources.add(text(source,"source"))) throw invalid("duplicate source cutoff");
                equal(text(source,"snapshot_id"),snapshot,"cutoff snapshot");
                LocalDate date=LocalDate.parse(text(source,"observed_through"));
                observedBySource.put(text(source,"source"),date);
                OffsetDateTime timestamp=OffsetDateTime.parse(text(source,"available_at"));
                cutoffRecords.put(text(source,"source"),new SourceCutoff(date,timestamp));
                if (!timestamp.getOffset().equals(ZoneOffset.ofHours(9))) throw invalid("cutoff timezone");
                if (date.isAfter(timestamp.toLocalDate())) throw invalid("observed after availability");
                if (date.isAfter(observed)) observed=date;
                if (timestamp.toLocalDate().isAfter(available)) available=timestamp.toLocalDate();
            }
            if (!sources.equals(DATA_ROLES)) throw invalid("all data source cutoffs required");

            List<FacilityRecord> records=new ArrayList<>(); Map<String,Capability> caps=new LinkedHashMap<>();
            Set<String> ids=new HashSet<>();
            for (JsonNode f:array(m,"facilities")) {
                fields(f,"facility_id","model_facility_key","display_name","facility_type","supported","reason_code",
                        "location","evidence","capabilities","limitations");
                String id=text(f,"facility_id");
                if (!ids.add(id) || !OfficialFacilityMapping.KEYS.containsKey(id)) throw invalid("unknown/duplicate facility");
                equal(text(f,"model_facility_key"),OfficialFacilityMapping.KEYS.get(id),"facility key");
                equal(text(f,"display_name"),OfficialFacilityMapping.NAMES.get(id),"display name");
                boolean supported=bool(f,"supported");
                List<String> limits=strings(f,"limitations");
                if (!limits.containsAll(List.of("DAILY_GRAIN_ONLY","TEXT_NOT_USED_IN_MODEL","NO_FEE_DATA_IN_TRAINING","NOT_CAUSAL",
                        "TARGET_NOT_USED_IN_TOTAL","INDOOR_OUTDOOR_NOT_VALIDATED")))
                    throw invalid("input/model limitations missing");
                JsonNode location=f.get("location");
                fields(location,"region","address","lat","lon","indoor_outdoor");
                Double lat=coordinate(location,"lat",-90,90),lon=coordinate(location,"lon",-180,180);
                if ((lat==null)!=(lon==null)) throw invalid("coordinate pair");
                String indoor=nullableText(location,"indoor_outdoor");
                FacilitySnapshot facility=new FacilitySnapshot(id,text(f,"display_name"),FacilityType.valueOf(text(f,"facility_type")),
                        nullableText(location,"region"),nullableText(location,"address"),lat,lon,
                        indoor==null?null:IndoorOutdoor.valueOf(indoor),supported);
                records.add(new FacilityRecord(facility,List.of(),new Coverage(null,null,null,RealFacilityCatalog.COVERAGE_REASON)));
                if (!supported) {
                    text(f,"reason_code");
                    if (!f.get("capabilities").isNull() || !f.get("evidence").isNull()) throw invalid("unsupported facility must not declare capability");
                    continue;
                }
                if (!f.get("reason_code").isNull()) throw invalid("supported facility reason must be null");
                JsonNode evidence=f.get("evidence");
                fields(evidence,"observed_start","observed_end","anchor_start","anchor_end","as_of_verified");
                LocalDate os=date(evidence,"observed_start"),oe=date(evidence,"observed_end"),as=date(evidence,"anchor_start"),ae=date(evidence,"anchor_end");
                if (!bool(evidence,"as_of_verified") || os.isAfter(oe) || as.isAfter(ae) || as.isBefore(os) || ae.isAfter(oe)
                        || oe.isAfter(observedBySource.get("facility_daily"))) throw invalid("facility training/anchor evidence");
                JsonNode c=f.get("capabilities");
                fields(c,"first_date","last_date","min_days","max_days","max_forecast_days","operating_weekdays",
                        "closed_weekdays","closed_dates","event_types","period_interval_validated");
                LocalDate first=date(c,"first_date"),last=date(c,"last_date");
                int min=integer(c,"min_days"),max=integer(c,"max_days"),horizon=integer(c,"max_forecast_days");
                if (first.isAfter(last) || !first.isAfter(oe) || first.isBefore(LocalDate.of(2015,1,1))
                        || last.isAfter(LocalDate.of(2028,12,31)) || min<7 || max>182 || max<min || horizon<1
                        || ChronoUnit.DAYS.between(first,last)+1<min)
                    throw invalid("capability range");
                equal(strings(c,"event_types"),List.of("EXHIBITION"),"program types");
                if (bool(c,"period_interval_validated")) throw invalid("Phase2 requires unvalidated intervals; schedule-specific evidence is not implemented");
                Set<DayOfWeek> weekdays=weekdays(c,"operating_weekdays"),closedWeekdays=weekdays(c,"closed_weekdays");
                if (weekdays.isEmpty() || closedWeekdays.containsAll(weekdays)) throw invalid("operating weekdays missing or entirely closed");
                Set<LocalDate> closedDates=new HashSet<>();
                for (String d:strings(c,"closed_dates")) {
                    LocalDate closed=LocalDate.parse(d);
                    if(closed.isBefore(first) || closed.isAfter(last)) throw invalid("closure outside supported date range");
                    closedDates.add(closed);
                }
                Support support=new Support(id,snapshot,model,first,last,closedWeekdays,closedDates,false);
                caps.put(id,new Capability(support,min,max,horizon,weekdays));
            }
            if (caps.isEmpty()) throw invalid("no approved supported facility");
            return new RealAiManifest(model,snapshot,features,records,caps,observed,available,cutoffRecords);
        } catch (IOException | RuntimeException e) {
            // Do not attach parser/file errors containing private paths or manifest values.
            if (e instanceof IllegalArgumentException && e.getMessage()!=null && e.getMessage().startsWith("REAL manifest:")) throw (IllegalArgumentException)e;
            throw invalid("unreadable or invalid document");
        }
    }
    public boolean matchesFeatureRuns(Object value) {
        if(!(value instanceof List<?> list) || list.size()!=2)return false;
        return list.stream().allMatch(item->item instanceof Map<?,?> run && featureSetVersion.equals(run.get("feature_set_version")));
    }
    public boolean matchesSourceCutoffs(Object value) {
        if(!(value instanceof List<?> list) || list.size()!=sourceCutoffs.size()) return false;
        Set<String> seen=new HashSet<>();
        try {
            for(Object item:list) {
                if(!(item instanceof Map<?,?> source) || !(source.get("source") instanceof String name) || !seen.add(name))return false;
                SourceCutoff expected=sourceCutoffs.get(name);
                if(expected==null || !snapshotId.equals(source.get("snapshot_id")) || source.get("reason_code")!=null
                        || !expected.observedThrough().equals(LocalDate.parse((String)source.get("observed_through")))
                        || !expected.availableAt().equals(OffsetDateTime.parse((String)source.get("available_at"))))return false;
            }
        } catch(RuntimeException e) { return false; }
        return true;
    }

    /** Returns a stable local rejection code, or null when a remote I02 may be attempted. */
    public String rejection(NormalizedScenario sc, LocalDate origin) {
        Capability cap=sc==null?null:capabilities.get(sc.facilityId());
        if (cap==null) return "UNSUPPORTED_FACILITY";
        if (origin==null || origin.isBefore(latestObserved) || origin.isBefore(latestAvailable)
                || sc.startDate()==null || sc.endDate()==null || !sc.startDate().isAfter(origin)
                || sc.startDate().isBefore(cap.support().firstDate()) || sc.endDate().isAfter(cap.support().lastDate())
                || sc.eventType()!=NormalizedScenario.EventType.EXHIBITION || sc.operatingSchedule()==null
                || sc.operatingSchedule().daysOfWeek()==null || sc.operatingSchedule().closedDates()==null
                || sc.operatingSchedule().startTime()==null || sc.operatingSchedule().endTime()==null
                || !sc.operatingSchedule().startTime().isBefore(sc.operatingSchedule().endTime())
                || sc.operatingSchedule().daysOfWeek().isEmpty() || !cap.weekdays().containsAll(sc.operatingSchedule().daysOfWeek())
                || sc.confirmedAttributes()==null || !sc.confirmedAttributes().isEmpty()) return "OUT_OF_SUPPORTED_RANGE";
        long days=ChronoUnit.DAYS.between(sc.startDate(),sc.endDate())+1;
        if (days<cap.minDays() || days>cap.maxDays() || ChronoUnit.DAYS.between(origin,sc.endDate())>cap.maxForecastDays()
                || sc.operatingSchedule().closedDates().stream().anyMatch(d->d==null || d.isBefore(sc.startDate()) || d.isAfter(sc.endDate()))
                || cap.support().operatingDays(sc.startDate(),sc.endDate(),sc.operatingSchedule()).isEmpty()) return "OUT_OF_SUPPORTED_RANGE";
        return null;
    }
    private static void fields(JsonNode n,String... names) {
        if (n==null || !n.isObject() || !new HashSet<>(n.propertyNames()).equals(Set.of(names))) throw invalid("unknown or missing field");
    }
    private static String text(JsonNode n,String key) {
        JsonNode v=n.get(key); if (v==null || !v.isString() || v.asString().isBlank() || v.asString().length()>500) throw invalid("text field: "+key);
        return v.asString();
    }
    private static String nullableText(JsonNode n,String key) { return n.get(key).isNull()?null:text(n,key); }
    private static boolean bool(JsonNode n,String key) { if (!n.get(key).isBoolean()) throw invalid("boolean: "+key); return n.get(key).asBoolean(); }
    private static int integer(JsonNode n,String key) { if (!n.get(key).isIntegralNumber() || !n.get(key).canConvertToInt()) throw invalid("integer: "+key); return n.get(key).intValue(); }
    private static LocalDate date(JsonNode n,String key) { return LocalDate.parse(text(n,key)); }
    private static List<JsonNode> array(JsonNode n,String key) {
        if (!n.get(key).isArray()) throw invalid("array: "+key); List<JsonNode> out=new ArrayList<>(); n.get(key).forEach(out::add); return out;
    }
    private static List<String> strings(JsonNode n,String key) {
        List<String> out=new ArrayList<>(); for(JsonNode v:array(n,key)) { if(!v.isString() || v.asString().isBlank() || out.contains(v.asString())) throw invalid("string set: "+key); out.add(v.asString()); } return List.copyOf(out);
    }
    private static Set<DayOfWeek> weekdays(JsonNode n,String key) {
        Set<DayOfWeek> out=new HashSet<>();
        for(String s:strings(n,key)) out.add(switch(s) {
            case "MON" -> DayOfWeek.MONDAY; case "TUE" -> DayOfWeek.TUESDAY; case "WED" -> DayOfWeek.WEDNESDAY;
            case "THU" -> DayOfWeek.THURSDAY; case "FRI" -> DayOfWeek.FRIDAY; case "SAT" -> DayOfWeek.SATURDAY;
            case "SUN" -> DayOfWeek.SUNDAY; default -> throw invalid("weekday code");
        });
        return Set.copyOf(out);
    }
    private static Double coordinate(JsonNode n,String key,double low,double high) { var v=n.get(key); if(v.isNull())return null; if(!v.isNumber() || !Double.isFinite(v.doubleValue()) || v.doubleValue()<low || v.doubleValue()>high)throw invalid("coordinate"); return v.doubleValue(); }
    private static void equal(Object a,Object b,String field) { if(!Objects.equals(a,b))throw invalid(field+" mismatch"); }
    private static IllegalArgumentException invalid(String reason) { return new IllegalArgumentException("REAL manifest: "+reason); }
    private static String hash(Path file) throws IOException {
        MessageDigest digest=digest(); try(var in=Files.newInputStream(file)) { byte[] block=new byte[65536]; int count; while((count=in.read(block))!=-1)digest.update(block,0,count); } return HexFormat.of().formatHex(digest.digest());
    }
    private static MessageDigest digest() { try { return MessageDigest.getInstance("SHA-256"); } catch(java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); } }
    private static String bundleDigest(Map<String,String> hashes,Set<String> roles) {
        MessageDigest digest=digest(); roles.stream().sorted().forEach(role->digest.update((role+":"+hashes.get(role)+"\n").getBytes(StandardCharsets.UTF_8))); return HexFormat.of().formatHex(digest.digest());
    }
    private static String snapshotDigest(JsonNode manifest,Map<String,String> hashes) {
        var metadata=JSON.createObjectNode(); metadata.set("target_definition",manifest.get("target_definition"));
        var cutoffs=manifest.get("source_cutoffs").deepCopy();
        if(!cutoffs.isArray())throw invalid("source cutoffs array");
        for(var cutoff:cutoffs) { if(!cutoff.isObject())throw invalid("source cutoff object"); ((tools.jackson.databind.node.ObjectNode)cutoff).remove("snapshot_id"); }
        metadata.set("source_cutoffs",cutoffs);metadata.set("facilities",manifest.get("facilities"));
        MessageDigest digest=digest();DATA_ROLES.stream().sorted().forEach(role->digest.update((role+":"+hashes.get(role)+"\n").getBytes(StandardCharsets.UTF_8)));
        digest.update(("metadata:"+canonical(metadata)+"\n").getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest.digest());
    }
    /** Sorted object keys, preserved array order, normalized JSON numbers, UTF-8 strings. */
    private static String canonical(JsonNode node) {
        if(node.isObject())return "{"+node.propertyNames().stream().sorted().map(k->JSON.writeValueAsString(k)+":"+canonical(node.get(k))).collect(java.util.stream.Collectors.joining(","))+"}";
        if(node.isArray()) { List<String> items=new ArrayList<>();node.forEach(n->items.add(canonical(n)));return "["+String.join(",",items)+"]"; }
        if(node.isNumber())return node.decimalValue().stripTrailingZeros().toPlainString();
        return JSON.writeValueAsString(node);
    }
}
