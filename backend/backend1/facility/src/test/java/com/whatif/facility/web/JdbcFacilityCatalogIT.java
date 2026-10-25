package com.whatif.facility.web;

import com.whatif.common.DataMode;
import com.whatif.facility.api.FacilitySnapshot;
import com.whatif.facility.catalog.Coverage;
import com.whatif.facility.catalog.FacilityCatalog;
import com.whatif.facility.catalog.FacilityRecord;
import com.whatif.facility.jdbc.InvalidFacilityRowException;
import com.whatif.facility.jdbc.JdbcFacilityCatalog;
import com.whatif.facility.jdbc.JdbcFacilityCatalogGateway;
import com.whatif.facility.stub.InMemoryFacilityCatalog;
import com.whatif.facility.stub.InMemoryFacilityCatalogGateway;
import com.whatif.wiring.web.ApiExceptionHandler;
import com.whatif.wiring.web.RequestIdFilter;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import java.sql.DriverManager;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * JdbcFacilityCatalog를 실제 PostgreSQL에서 확인한다. B1 Flyway SQL(db/migration/b1)을 전용 스키마에 적용한다.
 * 일회용 DB에서만 실행: WHATIF_IT_DB_URL, WHATIF_IT_DB_USER, WHATIF_IT_DB_PASSWORD (B2 통합 시험과 같은 변수).
 * WHATIF_IT_DB_URL이 없으면 Assumptions로 건너뛴다(기본 build는 DB 없이 통과).
 * 스키마 b1_facility_it를 만들고 끝나면 지운다(B2 테이블·flyway 이력과 섞이지 않는다).
 */
@WebMvcTest(FacilityController.class)
@Import({ApiExceptionHandler.class, RequestIdFilter.class})
class JdbcFacilityCatalogIT {
    private static final String SCHEMA = "b1_facility_it";
    private static String url;
    private static String user;
    private static String password;
    private static JdbcClient jdbc;

    @TestConfiguration
    static class Beans {
        @Bean FacilityCatalog facilityCatalog() { return new JdbcFacilityCatalog(jdbc, DataMode.MOCK); }
    }

    @Autowired MockMvc mvc;

    @BeforeAll
    static void migrate() {
        url = System.getenv("WHATIF_IT_DB_URL");
        assumeTrue(url != null && !url.isBlank(), "WHATIF_IT_DB_URL 없음 → JDBC 시험 건너뜀");
        user = System.getenv("WHATIF_IT_DB_USER");
        password = System.getenv().getOrDefault("WHATIF_IT_DB_PASSWORD", "");
        Flyway flyway = Flyway.configure()
                .dataSource(url, user, password)
                .schemas(SCHEMA).defaultSchema(SCHEMA).createSchemas(true)
                .locations("filesystem:" + System.getProperty("whatif.it.b1-migrations"))
                .cleanDisabled(false)
                .load();
        flyway.clean();
        flyway.migrate();
        jdbc = JdbcClient.create(new DriverManagerDataSource(
                url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA, user, password));
        // 비활성 시설: P02·P03·Gateway 어디에도 안 나와야 한다
        jdbc.sql("INSERT INTO facility_master (facility_id, name, facility_type, supported, active) "
                + "VALUES ('FAC_IT_INACTIVE', '비활성 시험 시설', 'MUSEUM', TRUE, FALSE)").update();
    }

    @AfterAll
    static void dropSchema() throws Exception {
        if (jdbc == null) return;
        try (var c = DriverManager.getConnection(url, user, password); var st = c.createStatement()) {
            st.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @ParameterizedTest(name = "jdbc {0} == examples/{1}")
    @CsvSource({
            "/api/v1/planner/options, 01_options.json",
            "/api/v1/facilities, 02_facilities.json",
            "/api/v1/facilities?predictable=true&keyword=데모&facility_type=EXHIBITION_HALL&region=DEMO, 02_facilities.json",
            "/api/v1/facilities/FAC_DEMO_001, 03_facility_detail.json"})
    void sameAsExamples(String url, String example) throws Exception {
        MvcResult r = mvc.perform(get(url)).andReturn();
        assertEquals(200, r.getResponse().getStatus(), r.getResponse().getContentAsString());
        assertEquals(List.of(), JsonDiff.diff(JsonDiff.example(example), JsonDiff.JSON.readTree(r.getResponse().getContentAsString())));
    }

    @Test
    void sameDataAsMemory() {
        JdbcFacilityCatalog db = new JdbcFacilityCatalog(jdbc, DataMode.MOCK);
        assertEquals(new InMemoryFacilityCatalog().all(), db.all());
        assertEquals(new InMemoryFacilityCatalogGateway().findById("FAC_DEMO_001"), new JdbcFacilityCatalogGateway(db).findById("FAC_DEMO_001"));
    }

    @Test
    void inactiveIsNotFound() throws Exception {
        JdbcFacilityCatalogGateway gw = new JdbcFacilityCatalogGateway(new JdbcFacilityCatalog(jdbc, DataMode.MOCK));
        assertTrue(gw.findById("FAC_IT_INACTIVE").isEmpty());
        assertTrue(gw.findById("NOPE").isEmpty());
        MvcResult r = mvc.perform(get("/api/v1/facilities/FAC_IT_INACTIVE")).andReturn();
        assertEquals(404, r.getResponse().getStatus());
        assertEquals("FACILITY_NOT_FOUND", error(r).get("code").asString());
    }

    @ParameterizedTest(name = "잘못된 행 {0}={1} → Gateway 예외, P03 500")
    @CsvSource(delimiter = '|', value = {
            "facility_type|NOPE|varchar",
            "indoor_outdoor|INSIDE|varchar",
            "aliases|{\"a\":1}|jsonb",
            "aliases|[1]|jsonb"})
    void invalidRowIs500(String column, String value, String sqlType) throws Exception {
        jdbc.sql("INSERT INTO facility_master (facility_id, name, facility_type, supported) "
                + "VALUES ('FAC_IT_BAD', '잘못된 시험 시설', 'MUSEUM', TRUE)").update();
        try {
            jdbc.sql("UPDATE facility_master SET " + column + " = CAST(:v AS " + sqlType + ") WHERE facility_id = 'FAC_IT_BAD'")
                    .param("v", value).update();
            JdbcFacilityCatalogGateway gw = new JdbcFacilityCatalogGateway(new JdbcFacilityCatalog(jdbc, DataMode.MOCK));
            InvalidFacilityRowException e = assertThrows(InvalidFacilityRowException.class, () -> gw.findById("FAC_IT_BAD"));
            assertTrue(e.getMessage().contains(column), e.getMessage());
            MvcResult r = mvc.perform(get("/api/v1/facilities/FAC_IT_BAD")).andReturn();
            assertEquals(500, r.getResponse().getStatus());
            assertEquals("INTERNAL_ERROR", error(r).get("code").asString());
            assertTrue(gw.findById("FAC_DEMO_001").isPresent());   // 다른 시설의 findById는 영향 없음
        } finally {
            jdbc.sql("DELETE FROM facility_master WHERE facility_id = 'FAC_IT_BAD'").update();
        }
    }

    /** REAL: 날짜는 DB 값, aggregation_unit·reason_code는 규칙 미정이라 null(TODO(AI/Data)). 시험용 가상 행. */
    @Test
    void realModeMapsColumns() {
        jdbc.sql("INSERT INTO facility_master (facility_id, name, aliases, facility_type, region, address, lat, lon, "
                + "indoor_outdoor, supported, coverage_start_date, coverage_end_date) VALUES ('FAC_IT_REAL', '시험 시설', "
                + "'[\"별칭\"]'::jsonb, 'MUSEUM', 'IT', '주소', 37.5, 127.0, 'MIXED', FALSE, DATE '2025-01-06', DATE '2025-12-28')").update();
        try {
            FacilityRecord r = new JdbcFacilityCatalog(jdbc, DataMode.REAL).find("FAC_IT_REAL").orElseThrow();
            assertEquals(new FacilitySnapshot("FAC_IT_REAL", "시험 시설", com.whatif.facility.api.FacilityType.MUSEUM, "IT", "주소",
                    37.5, 127.0, com.whatif.common.IndoorOutdoor.MIXED, false), r.snapshot());
            assertEquals(List.of("별칭"), r.aliases());
            assertEquals(new Coverage(LocalDate.of(2025, 1, 6), LocalDate.of(2025, 12, 28), null, null), r.coverage());
            assertEquals(Coverage.mockNone(), new JdbcFacilityCatalog(jdbc, DataMode.MOCK).find("FAC_IT_REAL").orElseThrow().coverage());
        } finally {
            jdbc.sql("DELETE FROM facility_master WHERE facility_id = 'FAC_IT_REAL'").update();
        }
    }

    private static JsonNode error(MvcResult r) throws Exception {
        return JsonDiff.JSON.readTree(r.getResponse().getContentAsString()).get("error");
    }
}
