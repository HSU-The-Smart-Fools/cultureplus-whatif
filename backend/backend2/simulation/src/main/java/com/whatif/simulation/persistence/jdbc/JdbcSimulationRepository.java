package com.whatif.simulation.persistence.jdbc;

import com.whatif.common.DataMode;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.RetryBackoff;
import com.whatif.simulation.domain.simulation.SimulationState;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.QueueUpdateResult;
import com.whatif.simulation.persistence.QueueUpdateResult.Outcome;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationRow;
import com.whatif.simulation.persistence.SimulationStateChange;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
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

    // I03 직전 확인용이라 deadline 전(DB 시계)에만 연장한다. 앱 시계가 DB보다 늦어도 deadline 뒤 I03를 보내지 않게 한다.
    private static final String RENEW_LEASE = """
            UPDATE simulation
               SET lease_until = now() + CAST(:lease_ms AS bigint) * interval '1 millisecond',
                   version = version + 1""" + OWNED + """

               AND now() < deadline_at
            RETURNING *""";

    // updated_at은 애플리케이션 시계 값이다. 인스턴스 간 시계 차이로 과거 값이 와도 뒤로 가지 않게 해
    // CHECK(updated_at >= created_at) 위반으로 종료 전환이 막히지 않게 한다.
    private static final String UPDATED_AT = "GREATEST(CAST(:updated_at AS timestamptz), updated_at)";

    private static final String UPDATE_OWNED_STATE = """
            UPDATE simulation
               SET status = :status,
                   progress = :progress,
                   current_step = :current_step,
                   failed_step = :failed_step,
                   error_jsonb = CAST(:error_jsonb AS jsonb),
                   dispatch_state = :dispatch_state,
                   ai_job_id = COALESCE(ai_job_id, :ai_job_id),
                   updated_at = %s,
                   lease_until = CASE WHEN :status IN ('QUEUED', 'RUNNING') THEN lease_until END,
                   version = version + 1""".formatted(UPDATED_AT) + OWNED + "\nRETURNING *";

    // 다음 시도 시각은 DB 시계 기준이고 deadline_at을 넘지 않는다(CONTRACT 4장 DB worker 큐 항목 "deadline이 상한").
    private static final String NEXT_ATTEMPT_CAPPED =
            "LEAST(now() + CAST(:delay_ms AS bigint) * interval '1 millisecond', deadline_at)";

    // 실패 후 재시도 예약: 재시도 횟수 +1, lease 반납. deadline이 이미 지났으면 0건(DEADLINE_REACHED).
    private static final String SCHEDULE_RETRY = """
            UPDATE simulation
               SET attempts = attempts + 1,
                   next_attempt_at = %s,
                   lease_until = NULL,
                   version = version + 1""".formatted(NEXT_ATTEMPT_CAPPED) + OWNED + """

               AND now() < deadline_at
            RETURNING *""";

    // 정상 폴링 예약: attempts 그대로, lease 반납. POLLING(ai_job_id 있음)에서만.
    private static final String SCHEDULE_POLL = """
            UPDATE simulation
               SET next_attempt_at = %s,
                   lease_until = NULL,
                   version = version + 1""".formatted(NEXT_ATTEMPT_CAPPED) + OWNED + """

               AND dispatch_state = 'POLLING'
               AND now() < deadline_at
            RETURNING *""";

    // deadline 초과 종료. progress·ai_job_id는 건드리지 않아 마지막 값이 남는다.
    // error_jsonb는 ApiError.error 형식이며 request_id는 최초 P06 요청 ID 컬럼(C3)을 그대로 쓴다.
    private static final String FAIL_ON_DEADLINE = """
            UPDATE simulation
               SET status = 'FAILED',
                   current_step = NULL,
                   failed_step = :failed_step,
                   error_jsonb = jsonb_build_object(
                           'code', CAST(:error_code AS text),
                           'message', CAST(:error_message AS text),
                           'field', NULL,
                           'details', '{}'::jsonb,
                           'request_id', request_id),
                   dispatch_state = 'DONE',
                   lease_until = NULL,
                   updated_at = %s,
                   version = version + 1""".formatted(UPDATED_AT) + OWNED + """

               AND now() >= deadline_at
            RETURNING *""";

    // 결과 저장과 같은 트랜잭션의 완료 전환. deadline 후에는 완료로 바꾸지 않는다(CONTRACT 5장 결과 저장 항목: deadline 후 FAILED).
    private static final String COMPLETE_OWNED = """
            UPDATE simulation
               SET status = :status,
                   progress = 100,
                   current_step = NULL,
                   failed_step = NULL,
                   error_jsonb = NULL,
                   dispatch_state = 'DONE',
                   lease_until = NULL,
                   updated_at = %s,
                   version = version + 1""".formatted(UPDATED_AT) + OWNED + """

               AND now() < deadline_at
            RETURNING *""";

    // AI UNSUPPORTED 종료. deadline 후에는 바꾸지 않는다(호출자가 FAILED+AI_TIMEOUT으로 끝냄). progress·ai_job_id 보존.
    private static final String FINISH_UNSUPPORTED = """
            UPDATE simulation
               SET status = 'UNSUPPORTED',
                   current_step = NULL,
                   failed_step = :failed_step,
                   error_jsonb = CAST(:error_jsonb AS jsonb),
                   dispatch_state = 'DONE',
                   lease_until = NULL,
                   updated_at = %s,
                   version = version + 1""".formatted(UPDATED_AT) + OWNED + """

               AND now() < deadline_at
            RETURNING *""";

    // 원인 없음·허용 목록 밖 I04 UNSUPPORTED의 FAILED 종료. FINISH_UNSUPPORTED와 같은 deadline 조건(deadline 후에는 호출자가
    // FAILED+AI_TIMEOUT으로 끝냄). progress·ai_job_id 보존.
    private static final String FAIL_BEFORE_DEADLINE = """
            UPDATE simulation
               SET status = 'FAILED',
                   current_step = NULL,
                   failed_step = :failed_step,
                   error_jsonb = CAST(:error_jsonb AS jsonb),
                   dispatch_state = 'DONE',
                   lease_until = NULL,
                   updated_at = %s,
                   version = version + 1""".formatted(UPDATED_AT) + OWNED + """

               AND now() < deadline_at
            RETURNING *""";

    // 조건부 UPDATE가 0건일 때 이유를 구분하려고 같은 소유자 조건과 deadline을 DB 시계로 다시 본다(안내용).
    private static final String OWNERSHIP_PROBE = """
            SELECT COALESCE(version = :expected_version AND status IN ('QUEUED', 'RUNNING') AND lease_until > now(), false)
                       AS owned,
                   now() >= deadline_at AS deadline_passed,
                   dispatch_state
              FROM simulation
             WHERE simulation_id = :simulation_id""";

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

    @Override
    public QueueUpdateResult scheduleRetry(SimulationRow owned, RetryBackoff backoff) {
        Objects.requireNonNull(owned, "owned");
        Objects.requireNonNull(backoff, "backoff");
        MapSqlParameterSource params = ownedParams(owned.simulationId(), owned.version())
                .addValue("delay_ms", positiveMillis(backoff.delayAfter(owned.attempts()), "delay"));
        Optional<SimulationRow> updated = jdbc.query(SCHEDULE_RETRY, params, ROW_MAPPER).stream().findFirst();
        return updated.map(QueueUpdateResult::applied)
                .orElseGet(() -> explainNotScheduled(owned.simulationId(), owned.version(), false));
    }

    @Override
    public QueueUpdateResult schedulePoll(String simulationId, long expectedVersion, Duration delay) {
        MapSqlParameterSource params = ownedParams(simulationId, expectedVersion)
                .addValue("delay_ms", positiveMillis(delay, "delay"));
        Optional<SimulationRow> updated = jdbc.query(SCHEDULE_POLL, params, ROW_MAPPER).stream().findFirst();
        return updated.map(QueueUpdateResult::applied)
                .orElseGet(() -> explainNotScheduled(simulationId, expectedVersion, true));
    }

    @Override
    public QueueUpdateResult failOnDeadline(String simulationId, long expectedVersion, SimulationStep failedStep,
                                            String message, Instant updatedAt) {
        Objects.requireNonNull(failedStep, "failedStep");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("message must not be blank");
        }
        MapSqlParameterSource params = ownedParams(simulationId, expectedVersion)
                .addValue("error_code", ApiErrorCode.AI_TIMEOUT.name(), Types.VARCHAR)
                .addValue("error_message", message, Types.VARCHAR);
        addEnum(params, "failed_step", failedStep);
        addInstant(params, "updated_at", updatedAt);
        Optional<SimulationRow> updated = jdbc.query(FAIL_ON_DEADLINE, params, ROW_MAPPER).stream().findFirst();
        if (updated.isPresent()) {
            return QueueUpdateResult.applied(updated.get());
        }
        Probe probe = probe(simulationId, expectedVersion);
        return QueueUpdateResult.of(probe != null && probe.owned() && !probe.deadlinePassed()
                ? Outcome.DEADLINE_NOT_REACHED : Outcome.NOT_OWNED);
    }

    @Override
    public QueueUpdateResult completeOwned(String simulationId, long expectedVersion, SimulationStatus resultStatus,
                                           Instant updatedAt) {
        if (resultStatus == null || !resultStatus.hasResult()) {
            throw new IllegalArgumentException("resultStatus must be COMPLETED or FALLBACK: " + resultStatus);
        }
        Objects.requireNonNull(updatedAt, "updatedAt");
        MapSqlParameterSource params = ownedParams(simulationId, expectedVersion);
        addEnum(params, "status", resultStatus);
        addInstant(params, "updated_at", updatedAt);
        Optional<SimulationRow> updated = jdbc.query(COMPLETE_OWNED, params, ROW_MAPPER).stream().findFirst();
        return updated.map(QueueUpdateResult::applied)
                .orElseGet(() -> explainNotScheduled(simulationId, expectedVersion, false));
    }

    @Override
    public QueueUpdateResult finishUnsupported(String simulationId, long expectedVersion, SimulationStep failedStep,
                                               String errorJson, Instant updatedAt) {
        Objects.requireNonNull(updatedAt, "updatedAt");
        MapSqlParameterSource params = ownedParams(simulationId, expectedVersion);
        addEnum(params, "failed_step", failedStep);
        addJson(params, "error_jsonb", errorJson);
        addInstant(params, "updated_at", updatedAt);
        Optional<SimulationRow> updated = jdbc.query(FINISH_UNSUPPORTED, params, ROW_MAPPER).stream().findFirst();
        return updated.map(QueueUpdateResult::applied)
                .orElseGet(() -> explainNotScheduled(simulationId, expectedVersion, false));
    }

    @Override
    public QueueUpdateResult failBeforeDeadline(String simulationId, long expectedVersion, SimulationStep failedStep,
                                                String errorJson, Instant updatedAt) {
        Objects.requireNonNull(failedStep, "failedStep");
        Objects.requireNonNull(errorJson, "errorJson");
        Objects.requireNonNull(updatedAt, "updatedAt");
        MapSqlParameterSource params = ownedParams(simulationId, expectedVersion);
        addEnum(params, "failed_step", failedStep);
        addJson(params, "error_jsonb", errorJson);
        addInstant(params, "updated_at", updatedAt);
        Optional<SimulationRow> updated = jdbc.query(FAIL_BEFORE_DEADLINE, params, ROW_MAPPER).stream().findFirst();
        return updated.map(QueueUpdateResult::applied)
                .orElseGet(() -> explainNotScheduled(simulationId, expectedVersion, false));
    }

    private QueueUpdateResult explainNotScheduled(String simulationId, long expectedVersion, boolean pollOnly) {
        Probe probe = probe(simulationId, expectedVersion);
        if (probe == null || !probe.owned()) {
            return QueueUpdateResult.of(Outcome.NOT_OWNED);
        }
        if (probe.deadlinePassed()) {
            return QueueUpdateResult.of(Outcome.DEADLINE_REACHED);
        }
        if (pollOnly && probe.dispatchState() != DispatchState.POLLING) {
            throw new IllegalStateException("schedulePoll requires dispatch_state POLLING but was "
                    + probe.dispatchState() + ": " + simulationId);
        }
        // 소유자·deadline 전인데 0건: UPDATE와 재확인 사이에 상태가 바뀐 경우(예: lease가 그 순간 만료).
        return QueueUpdateResult.of(Outcome.NOT_OWNED);
    }

    private record Probe(boolean owned, boolean deadlinePassed, DispatchState dispatchState) {
    }

    private Probe probe(String simulationId, long expectedVersion) {
        return jdbc.query(OWNERSHIP_PROBE, ownedParams(simulationId, expectedVersion), (rs, rowNum) -> new Probe(
                rs.getBoolean("owned"),
                rs.getBoolean("deadline_passed"),
                enumValue(rs, "dispatch_state", DispatchState.class))).stream().findFirst().orElse(null);
    }

    private static long positiveMillis(Duration value, String name) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be positive: " + value);
        }
        return value.toMillis();
    }

    private static MapSqlParameterSource ownedParams(String simulationId, long expectedVersion) {
        return new MapSqlParameterSource()
                .addValue("simulation_id", simulationId)
                .addValue("expected_version", expectedVersion);
    }

    private static long leaseMillis(Duration lease) {
        return positiveMillis(lease, "lease");
    }

    // column은 위 세 메서드의 상수만 들어온다(모두 UNIQUE 컬럼이라 결과는 0~1행).
    private Optional<SimulationRow> findOne(String column, String value) {
        return jdbc.query(SELECT + column + " = :value", new MapSqlParameterSource("value", value), ROW_MAPPER)
                .stream().findFirst();
    }
}
