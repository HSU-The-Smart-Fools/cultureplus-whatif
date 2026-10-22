package com.whatif.simulation.persistence.jdbc;

import com.whatif.simulation.persistence.SimulationResultRepository;
import com.whatif.simulation.persistence.SimulationResultRow;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

import static com.whatif.simulation.persistence.jdbc.JdbcValues.addInstant;
import static com.whatif.simulation.persistence.jdbc.JdbcValues.addJson;
import static com.whatif.simulation.persistence.jdbc.JdbcValues.instant;

@Repository
public class JdbcSimulationResultRepository implements SimulationResultRepository {

    // ON CONFLICT를 쓰지 않는다. 두 번째 저장은 pk_simulation_result 위반(DuplicateKeyException)으로 호출자에게 알린다.
    private static final String INSERT = """
            INSERT INTO simulation_result (simulation_id, public_result_jsonb, ai_result_jsonb, saved_at)
            VALUES (:simulation_id, CAST(:public_result_jsonb AS jsonb), CAST(:ai_result_jsonb AS jsonb), :saved_at)""";

    private static final String SELECT_BY_SIMULATION_ID = """
            SELECT simulation_id, public_result_jsonb, ai_result_jsonb, saved_at
              FROM simulation_result
             WHERE simulation_id = :simulation_id""";

    private static final RowMapper<SimulationResultRow> ROW_MAPPER = (rs, rowNum) -> new SimulationResultRow(
            rs.getString("simulation_id"),
            rs.getString("public_result_jsonb"),
            rs.getString("ai_result_jsonb"),
            instant(rs, "saved_at"));

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcSimulationResultRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(SimulationResultRow row) {
        MapSqlParameterSource params = new MapSqlParameterSource("simulation_id", row.simulationId());
        addJson(params, "public_result_jsonb", row.publicResultJson());
        addJson(params, "ai_result_jsonb", row.aiResultJson());
        addInstant(params, "saved_at", row.savedAt());
        jdbc.update(INSERT, params);
    }

    @Override
    public Optional<SimulationResultRow> findBySimulationId(String simulationId) {
        return jdbc.query(SELECT_BY_SIMULATION_ID, new MapSqlParameterSource("simulation_id", simulationId), ROW_MAPPER)
                .stream().findFirst();
    }
}
