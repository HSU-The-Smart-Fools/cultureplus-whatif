package com.whatif.facility.web;

import com.whatif.common.IndoorOutdoor;
import com.whatif.facility.api.FacilitySnapshot;
import com.whatif.facility.api.FacilityType;
import com.whatif.facility.catalog.Coverage;
import com.whatif.facility.catalog.FacilityCatalog;
import com.whatif.facility.catalog.FacilityRecord;
import com.whatif.wiring.web.ApiExceptionHandler;
import com.whatif.wiring.web.RequestIdFilter;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** P02 필터 규칙. 테스트 전용 가상 시설(실제 시설·자료가 아님)로 확인한다. data_mode 설정 키도 확인한다. */
@WebMvcTest(controllers = FacilityController.class, properties = "whatif.data-mode=REAL")
@Import({ApiExceptionHandler.class, RequestIdFilter.class})
class FacilitySearchTest {
    @TestConfiguration
    static class Beans {
        @Bean FacilityCatalog facilityCatalog() {
            List<FacilityRecord> rows = List.of(
                    row("T_A", "테스트 미술관 A", FacilityType.ART_MUSEUM, "R1", List.of("Alpha Gallery"), true),
                    row("T_B", "테스트 박물관 B", FacilityType.MUSEUM, "R2", List.of(), false),
                    row("T_C", "테스트 전시관 C", FacilityType.EXHIBITION_HALL, "R1", List.of(), true));
            return () -> rows;
        }

        static FacilityRecord row(String id, String name, FacilityType t, String region, List<String> aliases, boolean supported) {
            return new FacilityRecord(new FacilitySnapshot(id, name, t, region, null, null, null, IndoorOutdoor.INDOOR, supported),
                    aliases, new Coverage(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31), Coverage.CULTUREPLUS_WEEK, null));
        }
    }

    @Autowired MockMvc mvc;

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource(delimiter = '|', value = {
            "                                    | T_A,T_B,T_C",
            "?keyword=미술관                      | T_A",
            "?keyword=alpha                      | T_A",
            "?keyword=없는이름                    | ''",
            "?facility_type=MUSEUM               | T_B",
            "?region=R1                          | T_A,T_C",
            "?predictable=true                   | T_A,T_C",
            "?predictable=false                  | T_A,T_B,T_C",
            "?region=R1&facility_type=ART_MUSEUM | T_A"})
    void filters(String query, String expectedIds) throws Exception {
        MvcResult r = mvc.perform(get("/api/v1/facilities" + (query == null ? "" : query))).andReturn();
        assertEquals(200, r.getResponse().getStatus());
        JsonNode body = JsonDiff.JSON.readTree(r.getResponse().getContentAsString());
        List<String> ids = new ArrayList<>();
        body.get("facilities").forEach(f -> ids.add(f.get("facility_id").asString()));
        assertEquals(expectedIds.isEmpty() ? List.of() : List.of(expectedIds.split(",")), ids);
        assertEquals("REAL", body.get("data_mode").asString());
    }
}
