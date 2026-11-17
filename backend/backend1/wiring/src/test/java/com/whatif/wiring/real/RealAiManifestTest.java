package com.whatif.wiring.real;

import com.whatif.facility.catalog.RealFacilityCatalog;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.node.ObjectNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class RealAiManifestTest {
    @TempDir Path temp;
    static ObjectNode facility(ObjectNode m) { return (ObjectNode)m.get("facilities").get(0); }
    static ObjectNode cap(ObjectNode m) { return (ObjectNode)facility(m).get("capabilities"); }
    @Test void mapsApprovedCatalogWithoutInventingCultureplusCoverage() throws Exception {
        var manifest=RealAiManifest.load(ManifestSample.create(temp)); var catalog=new RealFacilityCatalog(manifest.facilities());
        assertEquals(2,catalog.all().size()); assertEquals(1,catalog.search(null,null,null,true).size());
        var north=catalog.find("FAC_SEMA_BUKSEOUL").orElseThrow();
        assertEquals("서울시립 북서울미술관",north.snapshot().name()); assertTrue(north.snapshot().supported());
        assertNull(north.snapshot().lat()); assertNull(north.snapshot().address());
        assertNull(north.coverage().aggregationUnit()); assertEquals(RealFacilityCatalog.COVERAGE_REASON,north.coverage().reasonCode());
        assertFalse(catalog.find("FAC_SEMA_PHOTO").orElseThrow().snapshot().supported());
        assertTrue(catalog.find("UNKNOWN").isEmpty()); assertTrue(catalog.find("FAC_DEMO_001").isEmpty());
        assertNull(manifest.rejection(ManifestSample.scenario(),LocalDate.parse("2026-11-15")));
        assertEquals("UNSUPPORTED_FACILITY",manifest.rejection(ManifestSample.facility("FAC_SEMA_PHOTO"),LocalDate.parse("2026-11-15")));
        assertThrows(UnsupportedOperationException.class,()->manifest.facilities().clear());
    }
    @Test void rejectsFilesChangedAfterManifestWasWritten() throws Exception {
        Path file=ManifestSample.create(temp); Files.writeString(temp.resolve("model_bundle.bin"),"tampered");
        assertThrows(IllegalArgumentException.class,()->RealAiManifest.load(file));
    }
    @Test void rejectsMissingFile() { assertThrows(IllegalArgumentException.class,()->RealAiManifest.load(temp.resolve("missing"))); }
    @Test void rejectsDuplicateKeysAndTrailingJson() throws Exception {
        Path file=ManifestSample.create(temp); String json=Files.readString(file);
        Files.writeString(file,json.replaceFirst("\\{","{\"approved\":false,"));
        assertThrows(IllegalArgumentException.class,()->RealAiManifest.load(file));
        Files.writeString(file,json+"{}"); assertThrows(IllegalArgumentException.class,()->RealAiManifest.load(file));
    }
    @TestFactory Stream<DynamicTest> invalidDeclarationsFailClosed() {
        record Bad(String name,Consumer<ObjectNode> mutation) { }
        return Stream.of(
            new Bad("wrong contract",m->m.put("contract_version","BAI-1.0.0")),
            new Bad("approval missing",m->m.remove("approved")),
            new Bad("approval false",m->m.put("approved",false)),
            new Bad("approval wrong type",m->m.put("approved","true")),
            new Bad("unknown root field",m->m.put("extra",true)),
            new Bad("model identity",m->m.put("model_version","3.1")),
            new Bad("snapshot identity",m->m.put("data_snapshot_id","arbitrary")),
            new Bad("wrong unit",m->((ObjectNode)m.get("target_definition")).put("unit","VISITS")),
            new Bad("wrong target",m->((ObjectNode)m.get("target_definition")).put("target","FACILITY_INFLOW")),
            new Bad("unknown ID",m->facility(m).put("facility_id","INVENTED")),
            new Bad("wrong branch",m->facility(m).put("model_facility_key","SeMA_남서울미술관")),
            new Bad("wrong display name",m->facility(m).put("display_name","임의 시설")),
            new Bad("unverified asof",m->((ObjectNode)facility(m).get("evidence")).put("as_of_verified",false)),
            new Bad("anchor outside training",m->((ObjectNode)facility(m).get("evidence")).put("anchor_end","2026-11-30")),
            new Bad("period too large",m->cap(m).put("max_days",183)),
            new Bad("unsupported program",m->cap(m).putArray("event_types").add("EDUCATION")),
            new Bad("unapproved interval",m->cap(m).put("period_interval_validated",true)),
            new Bad("unknown weekday",m->cap(m).putArray("operating_weekdays").add("SATURDAY")),
            new Bad("missing limitations",m->facility(m).putArray("limitations")),
            new Bad("invalid latitude",m->((ObjectNode)facility(m).get("location")).put("lat",100)),
            new Bad("missing role",m->((tools.jackson.databind.node.ArrayNode)m.get("artifacts")).remove(0)),
            new Bad("hash mismatch",m->((ObjectNode)m.get("artifacts").get(0)).put("sha256","0".repeat(64))),
            new Bad("path traversal",m->((ObjectNode)m.get("artifacts").get(0)).put("path","../outside")),
            new Bad("cutoff unknown",m->((ObjectNode)m.get("source_cutoffs").get(0)).putNull("available_at")),
            new Bad("no supported facilities",m->{facility(m).put("supported",false);facility(m).put("reason_code","NOT_APPROVED");facility(m).putNull("evidence");facility(m).putNull("capabilities");})
        ).map(b->DynamicTest.dynamicTest(b.name(),()->{
            Path dir=Files.createTempDirectory(temp,"case"); var doc=ManifestSample.document(dir); b.mutation().accept(doc);
            if(!b.name().equals("snapshot identity")) ManifestSample.resignMetadata(doc);
            Path file=ManifestSample.write(dir,doc); assertThrows(IllegalArgumentException.class,()->RealAiManifest.load(file));
        }));
    }
    @Test void changedClosuresCannotReuseSnapshotIdentity() throws Exception {
        var document=ManifestSample.document(temp);cap(document).putArray("closed_dates").add("2026-11-21");
        var path=ManifestSample.write(temp,document);assertThrows(IllegalArgumentException.class,()->RealAiManifest.load(path));
        ManifestSample.resignMetadata(document);ManifestSample.write(temp,document);
        var manifest=RealAiManifest.load(path);assertTrue(manifest.supports().getFirst().closedDates().contains(LocalDate.parse("2026-11-21")));
    }
    @Test void rejectsInputsOutsidePinnedCapabilityWithoutRemoteCalls() throws Exception {
        var manifest=RealAiManifest.load(ManifestSample.create(temp)); var s=ManifestSample.scenario();
        assertEquals("OUT_OF_SUPPORTED_RANGE",manifest.rejection(s,LocalDate.parse("2026-11-13")));
        var monday=new com.whatif.scenario.model.NormalizedScenario(s.programName(),s.eventType(),s.description(),s.facilityId(),
                s.startDate(),s.endDate(),new com.whatif.scenario.model.NormalizedScenario.Schedule(List.of(java.time.DayOfWeek.MONDAY),
                s.operatingSchedule().startTime(),s.operatingSchedule().endTime(),List.of()),null,null,null,List.of());
        assertEquals("OUT_OF_SUPPORTED_RANGE",manifest.rejection(monday,LocalDate.parse("2026-11-15")));
    }
}
