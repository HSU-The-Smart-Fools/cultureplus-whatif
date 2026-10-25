package com.whatif.facility.jdbc;

import com.whatif.common.DataMode;
import com.whatif.common.IndoorOutdoor;
import com.whatif.facility.api.FacilitySnapshot;
import com.whatif.facility.api.FacilityType;
import com.whatif.facility.catalog.Coverage;
import com.whatif.facility.catalog.FacilityCatalog;
import com.whatif.facility.catalog.FacilityRecord;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * facility_master(V202610131726__b1_facility.sql)를 Spring JDBC로 읽는다. JPA는 쓰지 않는다(B2와 같은 방식).
 * - active=FALSE 행은 없는 시설과 같다(P03 404, Gateway empty → B2 404).
 * - 값이 계약 밖인 행(facility_type·indoor_outdoor 모르는 값, aliases가 문자열 배열이 아님)은 {@link InvalidFacilityRowException}.
 *   P02·P03·findById 모두 같은 매퍼를 쓰므로 그 행이 걸리면 500이다(조용히 건너뛰지 않는다).
 * - search는 FacilityCatalog 기본 구현(전체를 읽어 메모리에서 거른다). 소규모 목록 전제(CONTRACT 1장).
 */
public final class JdbcFacilityCatalog implements FacilityCatalog {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SELECT = """
            SELECT facility_id, name, aliases::text AS aliases, facility_type, region, address, lat, lon,
                   indoor_outdoor, supported, coverage_start_date, coverage_end_date
            FROM facility_master
            """;

    private final JdbcClient jdbc;
    private final DataMode dataMode;
    private final RowMapper<FacilityRecord> mapper = this::map;

    public JdbcFacilityCatalog(JdbcClient jdbc, DataMode dataMode) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.dataMode = Objects.requireNonNull(dataMode, "dataMode");
    }

    @Override
    public List<FacilityRecord> all() {
        return jdbc.sql(SELECT + "WHERE active ORDER BY facility_id").query(mapper).list();
    }

    @Override
    public Optional<FacilityRecord> find(String facilityId) {
        return jdbc.sql(SELECT + "WHERE facility_id = :id AND active").param("id", facilityId).query(mapper).optional();
    }

    private FacilityRecord map(ResultSet rs, int rowNum) throws SQLException {
        String id = rs.getString("facility_id");
        FacilitySnapshot snapshot = new FacilitySnapshot(
                id,
                rs.getString("name"),
                enumValue(FacilityType.class, id, "facility_type", rs.getString("facility_type")),
                rs.getString("region"),
                rs.getString("address"),
                rs.getObject("lat", Double.class),
                rs.getObject("lon", Double.class),
                enumValue(IndoorOutdoor.class, id, "indoor_outdoor", rs.getString("indoor_outdoor")),
                rs.getBoolean("supported"));
        return new FacilityRecord(snapshot, aliases(id, rs.getString("aliases")),
                coverage(id, rs.getObject("coverage_start_date", LocalDate.class), rs.getObject("coverage_end_date", LocalDate.class)));
    }

    /**
     * MOCK은 실제 coverage가 없다 → Coverage.mockNone()(examples/03, CONTRACT 7장).
     * TODO(AI/Data): REAL의 aggregation_unit·reason_code 규칙이 계약에 없다(DB에도 열이 없다). 확정 전에는 날짜만 DB 값, 나머지 null.
     */
    private Coverage coverage(String id, LocalDate start, LocalDate end) {
        if (dataMode == DataMode.MOCK) return Coverage.mockNone();
        try {
            return new Coverage(start, end, null, null);
        } catch (IllegalArgumentException e) {
            throw new InvalidFacilityRowException(id, "coverage", e.getMessage());
        }
    }

    private static List<String> aliases(String id, String json) {
        JsonNode node;
        try {
            node = JSON.readTree(json);
        } catch (RuntimeException e) {
            throw new InvalidFacilityRowException(id, "aliases", "JSON이 아님");
        }
        if (node == null || !node.isArray()) throw new InvalidFacilityRowException(id, "aliases", "배열이 아님");
        List<String> out = new ArrayList<>();
        for (JsonNode a : node) {
            if (!a.isString()) throw new InvalidFacilityRowException(id, "aliases", "문자열이 아닌 원소");
            out.add(a.asString());
        }
        return out;
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String id, String column, String value) {
        if (value == null) {
            if (type == FacilityType.class) throw new InvalidFacilityRowException(id, column, "null");
            return null;
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            throw new InvalidFacilityRowException(id, column, "모르는 값 " + value);
        }
    }
}
