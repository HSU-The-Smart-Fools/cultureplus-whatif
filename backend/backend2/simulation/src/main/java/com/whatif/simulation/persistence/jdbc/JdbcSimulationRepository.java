package com.whatif.simulation.persistence.jdbc;

import com.whatif.common.DataMode;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationRow;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

import static com.whatif.simulation.persistence.jdbc.JdbcValues.addDate;
import static com.whatif.simulation.persistence.jdbc.JdbcValues.addEnum;
import static com.whatif.simulation.persistence.jdbc.JdbcValues.addInstant;
import static com.whatif.simulation.persistence.jdbc.JdbcValues.addJson;
import static com.whatif.simulation.persistence.jdbc.JdbcValues.date;
import static com.whatif.simulation.persistence.jdbc.JdbcValues.enumValue;
import static com.whatif.simulation.persistence.jdbc.JdbcValues.instant;

@Repository
public class JdbcSimulationRepository implements SimulationRepository {

    private static final String COLUMNS = """
            simulation_id, plan_id, idempotency_key, public_request_hash, request_id,
            normalized_request_jsonb, facility_snapshot_jsonb, accepted_response_jsonb, ai_request_jsonb,
            fallback_model_versions_jsonb, ai_job_id, data_mode, forecast_origin, data_snapshot_id, model_version,
            status, progress, current_step, failed_step, error_jsonb, created_at, updated_at, deadline_at,
            dispatch_state, attempts, next_attempt_at, lease_until, version""";

    // DB 기본값(attempts, next_attempt_at, version)에 기대지 않고 모든 컬럼을 명시한다.
    private static final String INSERT = """
            INSERT INTO simulation (%s)
            VALUES (:simulation_id, :plan_id, :idempotency_key, :public_request_hash, :request_id,
                    CAST(:normalized_request_jsonb AS jsonb), CAST(:facility_snapshot_jsonb AS jsonb),
                    CAST(:accepted_response_jsonb AS jsonb), CAST(:ai_request_jsonb AS jsonb),
                    CAST(:fallback_model_versions_jsonb AS jsonb), :ai_job_id, :data_mode, :forecast_origin,
                    :data_snapshot_id, :model_version, :status, :progress, :current_step, :failed_step,
                    CAST(:error_jsonb AS jsonb), :created_at, :updated_at, :deadline_at,
                    :dispatch_state, :attempts, :next_attempt_at, :lease_until, :version)""".formatted(COLUMNS);

    private static final String SELECT = "SELECT " + COLUMNS + " FROM simulation WHERE ";

    private static final RowMapper<SimulationRow> ROW_MAPPER = (rs, rowNum) -> new SimulationRow(
            rs.getString("simulation_id"),
            rs.getString("plan_id"),
            rs.getString("idempotency_key"),
            rs.getString("public_request_hash"),
            rs.getString("request_id"),
            rs.getString("normalized_request_jsonb"),
            rs.getString("facility_snapshot_jsonb"),
            rs.getString("accepted_response_jsonb"),
            rs.getString("ai_request_jsonb"),
            rs.getString("fallback_model_versions_jsonb"),
            rs.getString("ai_job_id"),
            enumValue(rs, "data_mode", DataMode.class),
            date(rs, "forecast_origin"),
            rs.getString("data_snapshot_id"),
            rs.getString("model_version"),
            enumValue(rs, "status", SimulationStatus.class),
            rs.getInt("progress"),
            enumValue(rs, "current_step", SimulationStep.class),
            enumValue(rs, "failed_step", SimulationStep.class),
            rs.getString("error_jsonb"),
            instant(rs, "created_at"),
            instant(rs, "updated_at"),
            instant(rs, "deadline_at"),
            enumValue(rs, "dispatch_state", DispatchState.class),
            rs.getInt("attempts"),
            instant(rs, "next_attempt_at"),
            instant(rs, "lease_until"),
            rs.getLong("version"));

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcSimulationRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(SimulationRow row) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("simulation_id", row.simulationId())
                .addValue("plan_id", row.planId())
                .addValue("idempotency_key", row.idempotencyKey())
                .addValue("public_request_hash", row.publicRequestHash())
                .addValue("request_id", row.requestId())
                .addValue("ai_job_id", row.aiJobId())
                .addValue("data_snapshot_id", row.dataSnapshotId())
                .addValue("model_version", row.modelVersion())
                .addValue("progress", row.progress())
                .addValue("attempts", row.attempts())
                .addValue("version", row.version());
        addJson(params, "normalized_request_jsonb", row.normalizedRequestJson());
        addJson(params, "facility_snapshot_jsonb", row.facilitySnapshotJson());
        addJson(params, "accepted_response_jsonb", row.acceptedResponseJson());
        addJson(params, "ai_request_jsonb", row.aiRequestJson());
        addJson(params, "fallback_model_versions_jsonb", row.fallbackModelVersionsJson());
        addJson(params, "error_jsonb", row.errorJson());
        addEnum(params, "data_mode", row.dataMode());
        addEnum(params, "status", row.status());
        addEnum(params, "current_step", row.currentStep());
        addEnum(params, "failed_step", row.failedStep());
        addEnum(params, "dispatch_state", row.dispatchState());
        addDate(params, "forecast_origin", row.forecastOrigin());
        addInstant(params, "created_at", row.createdAt());
        addInstant(params, "updated_at", row.updatedAt());
        addInstant(params, "deadline_at", row.deadlineAt());
        addInstant(params, "next_attempt_at", row.nextAttemptAt());
        addInstant(params, "lease_until", row.leaseUntil());
        jdbc.update(INSERT, params);
    }

    @Override
    public Optional<SimulationRow> findById(String simulationId) {
        return findOne("simulation_id", simulationId);
    }

    @Override
    public Optional<SimulationRow> findByPlanId(String planId) {
        return findOne("plan_id", planId);
    }

    @Override
    public Optional<SimulationRow> findByIdempotencyKey(String idempotencyKey) {
        return findOne("idempotency_key", idempotencyKey);
    }

    // column은 위 세 메서드의 상수만 들어온다(모두 UNIQUE 컬럼이라 결과는 0~1행).
    private Optional<SimulationRow> findOne(String column, String value) {
        return jdbc.query(SELECT + column + " = :value", new MapSqlParameterSource("value", value), ROW_MAPPER)
                .stream().findFirst();
    }
}
