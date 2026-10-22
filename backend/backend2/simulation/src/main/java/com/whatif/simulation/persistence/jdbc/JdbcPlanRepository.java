package com.whatif.simulation.persistence.jdbc;

import com.whatif.simulation.domain.plan.PlanState;
import com.whatif.simulation.persistence.PlanRepository;
import com.whatif.simulation.persistence.PlanRow;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;

import static com.whatif.simulation.persistence.jdbc.JdbcValues.addEnum;
import static com.whatif.simulation.persistence.jdbc.JdbcValues.addInstant;
import static com.whatif.simulation.persistence.jdbc.JdbcValues.addJson;
import static com.whatif.simulation.persistence.jdbc.JdbcValues.enumValue;
import static com.whatif.simulation.persistence.jdbc.JdbcValues.instant;

@Repository
public class JdbcPlanRepository implements PlanRepository {

    private static final String COLUMNS = """
            plan_id, version, state, structure_input_jsonb, attributes_jsonb, dictionary_version,
            scenario_jsonb, created_at, sealed_at""";

    private static final String INSERT = """
            INSERT INTO plan (%s)
            VALUES (:plan_id, :version, :state, CAST(:structure_input_jsonb AS jsonb), CAST(:attributes_jsonb AS jsonb),
                    :dictionary_version, CAST(:scenario_jsonb AS jsonb), :created_at, :sealed_at)""".formatted(COLUMNS);

    private static final String SELECT_BY_ID = "SELECT " + COLUMNS + " FROM plan WHERE plan_id = :plan_id";

    // 동시 P06 두 건이 같은 DRAFT를 봉인하면 뒤 요청은 앞 요청의 커밋을 기다린 뒤 state 조건으로 0건이 된다.
    private static final String SEAL_IF_DRAFT = """
            UPDATE plan
               SET state = 'SEALED', scenario_jsonb = CAST(:scenario_jsonb AS jsonb), sealed_at = :sealed_at
             WHERE plan_id = :plan_id AND state = 'DRAFT'""";

    private static final RowMapper<PlanRow> ROW_MAPPER = (rs, rowNum) -> new PlanRow(
            rs.getString("plan_id"),
            rs.getInt("version"),
            enumValue(rs, "state", PlanState.class),
            rs.getString("structure_input_jsonb"),
            rs.getString("attributes_jsonb"),
            rs.getString("dictionary_version"),
            rs.getString("scenario_jsonb"),
            instant(rs, "created_at"),
            instant(rs, "sealed_at"));

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcPlanRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(PlanRow row) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("plan_id", row.planId())
                .addValue("version", row.version())
                .addValue("dictionary_version", row.dictionaryVersion());
        addEnum(params, "state", row.state());
        addJson(params, "structure_input_jsonb", row.structureInputJson());
        addJson(params, "attributes_jsonb", row.attributesJson());
        addJson(params, "scenario_jsonb", row.scenarioJson());
        addInstant(params, "created_at", row.createdAt());
        addInstant(params, "sealed_at", row.sealedAt());
        jdbc.update(INSERT, params);
    }

    @Override
    public Optional<PlanRow> findById(String planId) {
        return jdbc.query(SELECT_BY_ID, new MapSqlParameterSource("plan_id", planId), ROW_MAPPER)
                .stream().findFirst();
    }

    @Override
    public boolean sealIfDraft(String planId, String scenarioJson, Instant sealedAt) {
        MapSqlParameterSource params = new MapSqlParameterSource("plan_id", planId);
        addJson(params, "scenario_jsonb", scenarioJson);
        addInstant(params, "sealed_at", sealedAt);
        return jdbc.update(SEAL_IF_DRAFT, params) == 1;
    }
}
