package com.whatif.wiring.real;

import com.whatif.scenario.model.NormalizedScenario;
import com.whatif.scenario.model.ScenarioInput;
import com.whatif.scenario.stub.BasicScenarioValidator;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Synthetic metadata/files only. These declarations never approve real models or training periods. */
public final class ManifestSample {
    public static final JsonMapper JSON=JsonMapper.builder().build();
    public static final List<String> MODEL=List.of("model_bundle","model_code","features","baseline","effect","anchor","cap");
    public static final List<String> DATA=List.of("facility_daily","programs","calendar","lg_audience");
    public static final List<String> LIMITS=List.of("DAILY_GRAIN_ONLY","TEXT_NOT_USED_IN_MODEL","NO_FEE_DATA_IN_TRAINING",
            "NOT_CAUSAL","TARGET_NOT_USED_IN_TOTAL","INDOOR_OUTDOOR_NOT_VALIDATED");
    private ManifestSample() { }
    public static ObjectNode document(Path directory) throws IOException {
        Files.createDirectories(directory);
        var root=JSON.createObjectNode();
        root.put("manifest_version","cultureplus-real-ai-1"); root.put("contract_version","BAI-1.1.0");
        root.put("data_mode","REAL"); root.put("approved",true);
        var target=root.putObject("target_definition"); target.put("target","OFFICIAL_ATTENDANCE"); target.put("unit","PERSONS");
        target.put("aggregation_unit","REQUEST_RELATIVE_7_DAY_OPERATING_DAYS");
        var artifacts=root.putArray("artifacts"); Map<String,String> hashes=new TreeMap<>();
        for(String role:java.util.stream.Stream.concat(MODEL.stream(),DATA.stream()).toList()) {
            byte[] data=("SYNTHETIC PHASE2 TEST ONLY: "+role).getBytes(StandardCharsets.UTF_8);
            Files.write(directory.resolve(role+".bin"),data); String hash=digest(data); hashes.put(role,hash);
            var a=artifacts.addObject(); a.put("role",role); a.put("path",role+".bin"); a.put("sha256",hash);
        }
        root.put("model_version","official_"+identity(hashes,MODEL)); root.put("data_snapshot_id","snapshot_"+identity(hashes,DATA));
        root.put("feature_set_version","features_"+hashes.get("features"));
        var cutoffs=root.putArray("source_cutoffs");
        for(String role:DATA) {
            var source=cutoffs.addObject(); source.put("source",role); source.put("observed_through","2026-11-14");
            source.put("available_at","2026-11-15T00:00:00+09:00"); source.put("snapshot_id",root.get("data_snapshot_id").asString());
        }
        var facilities=root.putArray("facilities");
        var f=facilities.addObject(); f.put("facility_id","FAC_SEMA_BUKSEOUL"); f.put("model_facility_key","SeMA_북서울미술관");
        f.put("display_name","서울시립 북서울미술관"); f.put("facility_type","ART_MUSEUM"); f.put("supported",true); f.putNull("reason_code");
        var location=f.putObject("location"); for(String key:List.of("region","address","lat","lon","indoor_outdoor")) location.putNull(key);
        var evidence=f.putObject("evidence"); evidence.put("observed_start","2025-01-01"); evidence.put("observed_end","2026-11-14");
        evidence.put("anchor_start","2026-11-01"); evidence.put("anchor_end","2026-11-14"); evidence.put("as_of_verified",true);
        var c=f.putObject("capabilities"); c.put("first_date","2026-11-16"); c.put("last_date","2026-11-29");
        c.put("min_days",7); c.put("max_days",14); c.put("max_forecast_days",14);
        c.putArray("operating_weekdays").add("SAT").add("SUN"); c.putArray("closed_weekdays"); c.putArray("closed_dates");
        c.putArray("event_types").add("EXHIBITION"); c.put("period_interval_validated",false); f.set("limitations",JSON.valueToTree(LIMITS));
        var disabled=f.deepCopy(); disabled.put("facility_id","FAC_SEMA_PHOTO"); disabled.put("model_facility_key","SeMA_사진미술관");
        disabled.put("display_name","서울시립 사진미술관"); disabled.put("supported",false); disabled.put("reason_code","MODEL_NOT_APPROVED");
        disabled.putNull("capabilities"); disabled.putNull("evidence"); facilities.add(disabled);
        resignMetadata(root);
        return root;
    }
    public static Path write(Path directory,ObjectNode document) throws IOException {
        Path file=directory.resolve("manifest.json"); Files.writeString(file,JSON.writeValueAsString(document)); return file;
    }
    public static Path create(Path directory) throws IOException { return write(directory,document(directory)); }
    public static NormalizedScenario scenario() {
        return new BasicScenarioValidator().validate(new ScenarioInput("계약 시험 전시","EXHIBITION","합성 시험 조건",
                "FAC_SEMA_BUKSEOUL","2026-11-16","2026-11-29",new ScenarioInput.Schedule(List.of("SAT","SUN"),"14:00","20:00",null),
                null,null,null,null,null,null)).normalized();
    }
    public static NormalizedScenario facility(String id) {
        var s=scenario(); return new NormalizedScenario(s.programName(),s.eventType(),s.description(),id,s.startDate(),s.endDate(),
                s.operatingSchedule(),s.fee(),s.indoorOutdoor(),s.targetAudience(),s.confirmedAttributes());
    }
    private static String identity(Map<String,String> hashes,List<String> roles) {
        StringBuilder canonical=new StringBuilder(); roles.stream().sorted().forEach(role->canonical.append(role).append(':').append(hashes.get(role)).append('\n'));
        return digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
    }
    public static void resignMetadata(ObjectNode root) {
        var metadata=JSON.createObjectNode();metadata.set("target_definition",root.get("target_definition"));
        var cutoffs=root.get("source_cutoffs").deepCopy();
        for(var cutoff:cutoffs)((ObjectNode)cutoff).remove("snapshot_id");
        metadata.set("source_cutoffs",cutoffs);metadata.set("facilities",root.get("facilities"));
        var hashes=new TreeMap<String,String>();for(var artifact:root.get("artifacts"))hashes.put(artifact.get("role").asString(),artifact.get("sha256").asString());
        StringBuilder value=new StringBuilder();DATA.stream().sorted().forEach(role->value.append(role).append(':').append(hashes.get(role)).append('\n'));
        value.append("metadata:").append(canonical(metadata)).append('\n');
        String id="snapshot_"+digest(value.toString().getBytes(StandardCharsets.UTF_8));root.put("data_snapshot_id",id);
        for(var source:root.get("source_cutoffs"))((ObjectNode)source).put("snapshot_id",id);
    }
    private static String canonical(tools.jackson.databind.JsonNode node) {
        if(node.isObject())return "{"+node.propertyNames().stream().sorted().map(k->JSON.writeValueAsString(k)+":"+canonical(node.get(k))).collect(java.util.stream.Collectors.joining(","))+"}";
        if(node.isArray()){java.util.ArrayList<String> items=new java.util.ArrayList<>();node.forEach(n->items.add(canonical(n)));return "["+String.join(",",items)+"]";}
        if(node.isNumber())return node.decimalValue().stripTrailingZeros().toPlainString();return JSON.writeValueAsString(node);
    }
    private static String digest(byte[] bytes) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); } catch(Exception e) { throw new IllegalStateException(e); } }
}
