package com.whatif.simulation.persistence.jdbc;

import com.whatif.common.DataMode;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.SimulationState;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationRow;
import com.whatif.simulation.persistence.SimulationStateChange;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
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

    // 실행 가능 작업을 잠그고(다른 세션이 잠근 행은 건너뜀) 같은 문장에서 lease·version을 갱신한다.
    // 조건은 ix_simulation_claim(next_attempt_at) WHERE status IN ('QUEUED','RUNNING')과 같다.
    // dispatch_state·ai_job_id·Public 상태·updated_at·attempts는 바꾸지 않는다(claim은 내부 소유권 변경일 뿐).
    // attempts는 실패 후 재시도 예약 횟수라서 재시도 예약에서만 올린다(DB 테스트 10_main_tests.sql 3장과 같은 규칙).
    private static final String CLAIM = """
            WITH claimable AS (
                SELECT simulation_id
                  FROM simulation
                 WHERE status IN ('QUEUED', 'RUNNING')
                   AND next_attempt_at <= now()
                   AND (lease_until IS NULL OR lease_until < now())
                 ORDER BY next_attempt_at, simulation_id
                 LIMIT :limit
                   FOR UPDATE SKIP LOCKED)
            UPDATE simulation s
               SET lease_until = now() + CAST(:lease_ms AS bigint) * interval '1 millisecond',
                   version = s.version + 1
              FROM claimable c
             WHERE s.simulation_id = c.simulation_id
            RETURNING s.*""";

    // 소유자 조건: claim·이전 갱신이 준 version, 비종료 상태, DB 시계로 유효한 lease.
    // 다른 세션이 행을 갱신 중이면 그 커밋을 기다린 뒤 이 조건을 다시 평가한다(READ COMMITTED).
    private static final String OWNED = "\n" + """
             WHERE simulation_id = :simulation_id
               AND version = :expected_version
               AND status IN ('QUEUED', 'RUNNING')
               AND lease_until > now()""";

    private static final String RENEW_LEASE = """
            UPDATE simulation
               SET lease_until = now() + CAST(:lease_ms AS bigint) * interval '1 millisecond',
                   version = version + 1""" + OWNED + "\nRETURNING *";

    private static final String UPDATE_OWNED_STATE = """
            UPDATE simulation
               SET status = :status,
                   progress = :progress,
                   current_step = :current_step,
                   failed_step = :failed_step,
                   error_jsonb = CAST(:error_jsonb AS jsonb),
                   dispatch_state = :dispatch_state,
                   ai_job_id = COALESCE(ai_job_id, :ai_job_id),
                   updated_at = :updated_at,
                   lease_until = CASE WHEN :status IN ('QUEUED', 'RUNNING') THEN lease_until END,
                   version = version + 1""" + OWNED + "\nRETURNING *";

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

    @Override
    public List<SimulationRow> claim(int limit, Duration lease) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive: " + limit);
        }
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("limit", limit)
                .addValue("lease_ms", leaseMillis(lease));
        // RETURNING 순서는 보장되지 않으므로 claim 순서(next_attempt_at, simulation_id)로 다시 정렬한다.
        return jdbc.query(CLAIM, params, ROW_MAPPER).stream()
                .sorted(Comparator.comparing(SimulationRow::nextAttemptAt).thenComparing(SimulationRow::simulationId))
                .toList();
    }

    @Override
    public Optional<SimulationRow> renewLease(String simulationId, long expectedVersion, Duration lease) {
        MapSqlParameterSource params = ownedParams(simulationId, expectedVersion)
                .addValue("lease_ms", leaseMillis(lease));
        return jdbc.query(RENEW_LEASE, params, ROW_MAPPER).stream().findFirst();
    }

    @Override
    public Optional<SimulationRow> updateOwnedState(String simulationId, long expectedVersion, SimulationStateChange change) {
        SimulationState state = change.state();
        MapSqlParameterSource params = ownedParams(simulationId, expectedVersion)
                .addValue("progress", state.progress())
                .addValue("ai_job_id", change.aiJobId(), Types.VARCHAR);
        addEnum(params, "status", state.status());
        addEnum(params, "current_step", state.currentStep());
        addEnum(params, "failed_step", state.failedStep());
        addEnum(params, "dispatch_state", change.dispatchState());
        addJson(params, "error_jsonb", change.errorJson());
        addInstant(params, "updated_at", change.updatedAt());
        return jdbc.query(UPDATE_OWNED_STATE, params, ROW_MAPPER).stream().findFirst();
    }

    private static MapSqlParameterSource ownedParams(String simulationId, long expectedVersion) {
        return new MapSqlParameterSource()
                .addValue("simulation_id", simulationId)
                .addValue("expected_version", expectedVersion);
    }

    private static long leaseMillis(Duration lease) {
        if (lease == null || lease.isNegative() || lease.isZero()) {
            throw new IllegalArgumentException("lease must be positive: " + lease);
        }
        return lease.toMillis();
    }

    // column은 위 세 메서드의 상수만 들어온다(모두 UNIQUE 컬럼이라 결과는 0~1행).
    private Optional<SimulationRow> findOne(String column, String value) {
        return jdbc.query(SELECT + column + " = :value", new MapSqlParameterSource("value", value), ROW_MAPPER)
                .stream().findFirst();
    }
}
