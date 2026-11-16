package com.whatif.simulation.worker;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.api.AiResultValidator;
import com.whatif.aiclient.api.ExpectedRun;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.api.ResultCheck;
import com.whatif.aiclient.dto.AiDtos.JobAccepted;
import com.whatif.aiclient.dto.AiDtos.JobRequest;
import com.whatif.aiclient.dto.AiDtos.JobResult;
import com.whatif.aiclient.dto.AiDtos.JobStatus;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.SimulationState;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.PlanRepository;
import com.whatif.simulation.persistence.PlanRow;
import com.whatif.simulation.persistence.QueueUpdateResult;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationResultRepository;
import com.whatif.simulation.persistence.SimulationRow;
import com.whatif.simulation.persistence.SimulationStateChange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * claim한 작업 하나를 처리한다. 모든 DB 갱신은 한 문장짜리 소유자 조건부 UPDATE(auto-commit)라
 * AI 네트워크 호출 동안 DB 트랜잭션·행 잠금을 잡지 않는다(CONTRACT 4장 단일 트랜잭션 항목). 갱신이 0건이면 소유권을 잃은 것이므로 손을 뗀다.
 *
 * <p>흐름: deadline 확인 → ai_job_id 없으면 I03(dispatch), 있으면 I04(poll) → 상태 반영 → 폴링·재시도 예약 또는 종료.
 * I04가 COMPLETED/FALLBACK이면 RUNNING + SAVE_RESULT(≤99)로 둔 뒤 I05 → AiResultValidator → Public 결과 조합 →
 * 결과 INSERT + 완료 전환을 한 트랜잭션으로 저장한다(I05 호출·검증은 트랜잭션 밖). I04가 UNSUPPORTED면 결과 없이 UNSUPPORTED로 끝낸다
 * (원인이 없거나 허용 목록 밖이면 FAILED + AI_RESPONSE_INVALID).
 *
 * <p>시각: lease·deadline 판정은 모두 DB 시계(조건부 UPDATE의 now())다. 애플리케이션 시계는 updated_at 값과
 * claim 직후 deadline 사전 확인(DB 조회를 아끼는 용도, 최종 판정은 DB)에만 쓴다.
 */
final class SimulationJobProcessor {

    private static final Logger log = LoggerFactory.getLogger(SimulationJobProcessor.class);

    /** I04/I05 없는 Job (AiClientException.aiCode). CONTRACT 5장 deadline 항목(AI_JOB_NOT_FOUND): FAILED, 새 Job으로 대체하지 않음. */
    static final String AI_JOB_NOT_FOUND = "AI_JOB_NOT_FOUND";
    /** I05 결과가 아직 없음(B1 예외의 code 또는 aiCode). 정상 대기로 다음 폴링에서 다시 본다. */
    static final String RESULT_NOT_READY = ApiErrorCode.RESULT_NOT_READY.name();
    private static final Set<String> ACCEPTED_STATUSES = Set.of("ACCEPTED", "QUEUED", "RUNNING");

    private final SimulationRepository simulations;
    private final PlanRepository plans;
    private final SimulationResultRepository results;
    private final InternalAiClient ai;
    private final AiResultValidator validator;
    private final ResultSaver saver;
    private final PublicResultComposer composer;
    private final AiJson json;
    private final WorkerSettings settings;
    private final Clock clock;

    SimulationJobProcessor(WorkerDependencies deps, AiJson json, WorkerSettings settings, Clock clock) {
        this(deps,json,settings,clock,false);
    }

    SimulationJobProcessor(WorkerDependencies deps, AiJson json, WorkerSettings settings, Clock clock, boolean publicV14Enabled) {
        this.composer = new PublicResultComposer(publicV14Enabled);
        this.simulations = deps.simulations();
        this.plans = deps.plans();
        this.results = deps.results();
        this.ai = deps.ai();
        this.validator = deps.validator();
        this.saver = new ResultSaver(deps.simulations(), deps.results(), deps.tx());
        this.json = json;
        this.settings = settings;
        this.clock = clock;
    }

    JobOutcome process(SimulationRow claimed) {
        try {
            if (!claimed.deadlineAt().isAfter(clock.instant())) {
                // 애플리케이션 시계로는 지났다. 실제 판정은 DB 시계(failOnDeadline 조건)가 한다.
                QueueUpdateResult r = failOnDeadline(claimed);
                if (r.outcome() != QueueUpdateResult.Outcome.DEADLINE_NOT_REACHED) {
                    return deadlineOutcome(r);
                }
            }
            return claimed.aiJobId() == null ? dispatch(claimed) : poll(claimed);
        } catch (RuntimeException e) {
            log.error("worker failed to process simulation {}; lease will expire and the job will be claimed again",
                    claimed.simulationId(), e);
            return JobOutcome.ERROR;
        }
    }

    // ---------------- I03 ----------------
    JobOutcome rejectSync(SimulationRow row){return fail(row,ApiErrorCode.AI_UNAVAILABLE,SimulationStep.DISPATCH);}

    private JobOutcome dispatch(SimulationRow claimed) {
        // 첫 claim(version 0 → 1)이고 재시도 예약이 없었으면 I03를 아직 보낸 적이 없다.
        // 그 외에는 이전 소유자가 I03를 보내고 응답을 저장하기 전에 멈췄을 수 있다(응답 유실).
        boolean firstDispatch = claimed.version() == 1 && claimed.attempts() == 0;
        if (!firstDispatch && !settings.i03ResendAllowed()) {
            log.warn("simulation {}: I03 may have been sent before and I03 resend is not allowed (idempotency unverified); "
                    + "waiting for deadline", claimed.simulationId());
            return retryOrDeadline(claimed, JobOutcome.DISPATCH_DEFERRED);
        }

        JobRequest request;
        try {
            request = json.readJobRequest(claimed.aiRequestJson());
        } catch (IllegalArgumentException e) {
            log.error("simulation {}: stored ai_request_jsonb is unreadable", claimed.simulationId(), e);
            return fail(claimed, ApiErrorCode.INTERNAL_ERROR, SimulationStep.DISPATCH);
        }
        if (!claimed.simulationId().equals(request.simulationId())) {
            log.error("simulation {}: ai_request_jsonb has simulation_id {}", claimed.simulationId(), request.simulationId());
            return fail(claimed, ApiErrorCode.INTERNAL_ERROR, SimulationStep.DISPATCH);
        }

        // 보내기 직전에 소유권과 deadline을 DB 시계로 다시 확인하고 I03 동안 lease를 보장한다
        // (늦은 worker의 중복 전송 방지, 앱 시계가 DB보다 늦어도 deadline 뒤에는 보내지 않음).
        Optional<SimulationRow> owned = simulations.renewLease(claimed.simulationId(), claimed.version(), settings.lease());
        if (owned.isEmpty()) {
            QueueUpdateResult r = failOnDeadline(claimed);
            return r.outcome() == QueueUpdateResult.Outcome.APPLIED ? JobOutcome.DEADLINE_FAILED : JobOutcome.OWNERSHIP_LOST;
        }
        SimulationRow row = owned.get();

        JobAccepted accepted;
        try {
            accepted = ai.createJob(request, row.requestId());
        } catch (AiClientException e) {
            return dispatchFailed(row, e.code(), e);
        }
        if (!isValidAcceptance(row, accepted)) {
            return dispatchFailed(row, ApiErrorCode.AI_RESPONSE_INVALID, null);
        }

        SimulationState current = stateOf(row);
        SimulationState next = "RUNNING".equals(accepted.status())
                ? new SimulationState(SimulationStatus.RUNNING, current.progress(), current.currentStep(), null)
                : current;   // ACCEPTED/QUEUED는 Public QUEUED 그대로(QUEUED current_step 규칙 미확정 → 바꾸지 않음)
        Optional<SimulationRow> saved;
        try {
            saved = simulations.updateOwnedState(row.simulationId(), row.version(),
                    new SimulationStateChange(next, null, DispatchState.POLLING, accepted.aiJobId(), clock.instant()));
        } catch (DuplicateKeyException e) {
            // 다른 Simulation이 이미 같은 ai_job_id를 가짐: AI 응답이 잘못됐다.
            log.error("simulation {}: ai_job_id {} already belongs to another simulation", row.simulationId(),
                    accepted.aiJobId());
            return fail(row, ApiErrorCode.AI_RESPONSE_INVALID, SimulationStep.DISPATCH);
        }
        if (saved.isEmpty()) {
            // AI에는 Job이 생겼지만 ID를 저장하지 못했다. 다음 소유자는 재전송 허용 여부에 따라 처리한다.
            log.warn("simulation {}: lost ownership before saving ai_job_id {}", row.simulationId(), accepted.aiJobId());
            return JobOutcome.OWNERSHIP_LOST;
        }
        return schedulePoll(saved.get(), JobOutcome.DISPATCHED);
    }

    private JobOutcome dispatchFailed(SimulationRow row, ApiErrorCode code, AiClientException cause) {
        log.warn("simulation {}: I03 failed with {}", row.simulationId(), code, cause);
        if (code == ApiErrorCode.IDEMPOTENCY_CONFLICT || !settings.i03ResendAllowed()
                || cause == null || !cause.retryable()) {
            // 같은 요청을 다시 보낼 수 없다(멱등 미확인 또는 payload 충돌). 원인 코드를 보존하고 종료한다.
            return fail(row, code, SimulationStep.DISPATCH);
        }
        return retryOrDeadline(row, JobOutcome.RETRY_SCHEDULED);
    }

    private static boolean isValidAcceptance(SimulationRow row, JobAccepted a) {
        return a != null
                && a.aiJobId() != null && !a.aiJobId().isBlank()
                && row.simulationId().equals(a.simulationId())
                && ACCEPTED_STATUSES.contains(a.status())
                && (a.dataSnapshotId() == null || a.dataSnapshotId().equals(row.dataSnapshotId()))
                && (a.modelVersion() == null || a.modelVersion().equals(row.modelVersion()))
                && (a.dataMode() == null || a.dataMode() == row.dataMode());
    }

    // ---------------- I04 ----------------

    private JobOutcome poll(SimulationRow row) {
        JobStatus status;
        try {
            status = ai.getJobStatus(row.aiJobId(), row.requestId());
        } catch (AiClientException e) {
            if (AI_JOB_NOT_FOUND.equals(e.aiCode())) {
                log.warn("simulation {}: AI job {} not found", row.simulationId(), row.aiJobId());
                return fail(row, e.code(), AiStatusMapper.failedStep(stateOf(row), true));
            }
            if (e.retryable()) {
                log.info("simulation {}: I04 transient failure {}", row.simulationId(), e.code());
                return retryOrDeadline(row, JobOutcome.RETRY_SCHEDULED);
            }
            log.warn("simulation {}: I04 failed with {}", row.simulationId(), e.code(), e);
            return fail(row, e.code(), AiStatusMapper.failedStep(stateOf(row), true));
        }
        if (status != null && (!row.aiJobId().equals(status.aiJobId())
                || (status.simulationId() != null && !row.simulationId().equals(status.simulationId())))) {
            log.error("simulation {}: I04 answered for job {} / simulation {}", row.simulationId(),
                    status.aiJobId(), status.simulationId());
            return fail(row, ApiErrorCode.AI_RESPONSE_INVALID, AiStatusMapper.failedStep(stateOf(row), true));
        }

        AiStatusMapper.Decision d = AiStatusMapper.decide(stateOf(row), true, status);
        return switch (d.kind()) {
            case KEEP -> schedulePoll(row, JobOutcome.POLLED);
            case UPDATE -> updateThenPoll(row, d.newState(), JobOutcome.POLLED);
            case WAIT_FOR_RESULT -> {
                if (d.newState().equals(stateOf(row))) {
                    yield fetchAndSaveResult(row);
                }
                // 결과 저장 전 공개 상태: RUNNING + SAVE_RESULT + ≤99 (CONTRACT 5장 상태 대응 항목)
                Optional<SimulationRow> saving = simulations.updateOwnedState(row.simulationId(), row.version(),
                        new SimulationStateChange(d.newState(), null, DispatchState.POLLING, null, clock.instant()));
                yield saving.map(this::fetchAndSaveResult).orElse(JobOutcome.OWNERSHIP_LOST);
            }
            case FAIL -> {
                if ("UNSUPPORTED".equals(status.status())) {
                    // 원인 없음·허용 목록 밖: 코드를 바꾸거나 만들지 않고 FAILED + AI_RESPONSE_INVALID (O-02)
                    log.warn("simulation {}: AI reported UNSUPPORTED without an allowed cause (ai error code: {}); failing with {}",
                            row.simulationId(), status.error() == null ? null : status.error().get("code"), d.failCode());
                    yield failInvalidUnsupported(row, d.failCode(), d.failedStep());
                }
                yield fail(row, d.failCode(), d.failedStep());
            }
            case UNSUPPORTED -> unsupported(row, d.failCode(), d.failedStep());
            case INVALID -> {
                log.warn("simulation {}: I04 response not understood: {}", row.simulationId(), status);
                yield retryOrDeadline(row, JobOutcome.RETRY_SCHEDULED);
            }
        };
    }

    private JobOutcome updateThenPoll(SimulationRow row, SimulationState next, JobOutcome outcome) {
        Optional<SimulationRow> saved = simulations.updateOwnedState(row.simulationId(), row.version(),
                new SimulationStateChange(next, null, DispatchState.POLLING, null, clock.instant()));
        return saved.map(s -> schedulePoll(s, outcome)).orElse(JobOutcome.OWNERSHIP_LOST);
    }

    // ---------------- I05 ----------------

    /** row는 RUNNING + SAVE_RESULT 상태의 소유 행. I05·검증·조합은 트랜잭션 밖, 저장만 한 트랜잭션. */
    private JobOutcome fetchAndSaveResult(SimulationRow row) {
        JobResult result;
        try {
            result = ai.getJobResult(row.aiJobId(), row.requestId());
        } catch (AiClientException e) {
            if (AI_JOB_NOT_FOUND.equals(e.aiCode())) {
                log.warn("simulation {}: AI job {} not found at I05", row.simulationId(), row.aiJobId());
                return fail(row, e.code(), SimulationStep.SAVE_RESULT);
            }
            if (e.code() == ApiErrorCode.RESULT_NOT_READY || RESULT_NOT_READY.equals(e.aiCode())) {
                return schedulePoll(row, JobOutcome.WAITING_FOR_RESULT);
            }
            if (e.retryable()) {
                log.info("simulation {}: I05 transient failure {}", row.simulationId(), e.code());
                return retryOrDeadline(row, JobOutcome.RETRY_SCHEDULED);
            }
            log.warn("simulation {}: I05 failed with {}", row.simulationId(), e.code(), e);
            return fail(row, e.code(), SimulationStep.SAVE_RESULT);
        }

        // 기대값은 접수 때 저장한 값(B2 데이터). 읽을 수 없으면 AI 잘못이 아니므로 INTERNAL_ERROR.
        ExpectedRun expected;
        try {
            expected = expectedRun(row);
        } catch (RuntimeException e) {
            log.error("simulation {}: stored submission data cannot build ExpectedRun", row.simulationId(), e);
            return fail(row, ApiErrorCode.INTERNAL_ERROR, SimulationStep.SAVE_RESULT);
        }

        List<String> violations = validate(expected, result);
        if (!violations.isEmpty()) {
            log.warn("simulation {}: I05 result rejected by AiResultValidator: {}", row.simulationId(), violations);
            return fail(row, ApiErrorCode.AI_RESPONSE_INVALID, SimulationStep.SAVE_RESULT);
        }
        SimulationStatus resultStatus = SimulationStatus.valueOf(result.status());   // 검증기가 COMPLETED|FALLBACK만 통과시킴
        // 도메인 규칙으로 한 번 더: 결과 공개는 RUNNING + SAVE_RESULT에서만
        SimulationState saving = stateOf(row);
        if (resultStatus == SimulationStatus.COMPLETED) {
            saving.toCompleted();
        } else {
            saving.toFallback();
        }

        String publicResult;
        try {
            PlanRow plan = plans.findById(row.planId())
                    .orElseThrow(() -> new IllegalStateException("plan " + row.planId() + " not found"));
            publicResult = composer.compose(row, plan, result);
        } catch (PublicResultComposer.InvalidAiResultException e) {
            log.warn("simulation {}: I05 result is not the contract structure: {}", row.simulationId(), e.getMessage());
            return fail(row, ApiErrorCode.AI_RESPONSE_INVALID, SimulationStep.SAVE_RESULT);
        } catch (IllegalStateException e) {
            log.error("simulation {}: cannot compose public result from stored submission", row.simulationId(), e);
            return fail(row, ApiErrorCode.INTERNAL_ERROR, SimulationStep.SAVE_RESULT);
        }

        QueueUpdateResult saved;
        try {
            saved = saver.save(row, resultStatus, publicResult, json.writeJobResult(result), clock.instant());
        } catch (DuplicateKeyException e) {
            return explainDuplicateResult(row);
        } catch (DataAccessException e) {
            // DB 저장 실패: 트랜잭션은 롤백됐다. 같은 Job 결과를 다시 조회·저장하도록 재시도(deadline 후 FAILED, CONTRACT 5장 결과 저장 항목).
            log.warn("simulation {}: saving the result failed; will fetch and save again", row.simulationId(), e);
            return retryOrDeadline(row, JobOutcome.RESULT_SAVE_RETRY);
        }
        return switch (saved.outcome()) {
            case APPLIED -> resultStatus == SimulationStatus.COMPLETED ? JobOutcome.COMPLETED : JobOutcome.FALLBACK;
            case DEADLINE_REACHED -> deadlineOutcome(failOnDeadline(row));
            case NOT_OWNED, DEADLINE_NOT_REACHED -> JobOutcome.OWNERSHIP_LOST;
        };
    }

    /** B1 검증기 경계. 검증기가 잘못된 입력에서 던진 예외(NPE·ClassCastException 등)는 AI 응답 불일치로 본다. */
    private List<String> validate(ExpectedRun expected, JobResult result) {
        try {
            ResultCheck check = validator.check(expected, result);
            if (check == null || check.violations() == null) {
                return List.of("validator returned no result");
            }
            return check.violations();
        } catch (RuntimeException e) {
            return List.of("validator rejected malformed result: " + e.getClass().getSimpleName());
        }
    }

    private ExpectedRun expectedRun(SimulationRow row) {
        return new ExpectedRun(row.simulationId(), row.aiJobId(), row.forecastOrigin(), row.dataMode(),
                row.modelVersion(), row.dataSnapshotId(), json.readStringList(row.fallbackModelVersionsJson()),
                json.readJobRequest(row.aiRequestJson()).simulationRequest());
    }

    /**
     * 결과 PK 중복. 결과 저장과 완료 전환은 한 트랜잭션이므로 결과 행이 있으면 보통 다른 worker가 이미 완료한 것이다.
     * 그 경우에만 손을 떼고(내 결과는 버림), 비종료인데 결과가 있으면 불변식 위반이라 아무것도 바꾸지 않고 오류로 남긴다.
     */
    private JobOutcome explainDuplicateResult(SimulationRow row) {
        Optional<SimulationRow> current = simulations.findById(row.simulationId());
        boolean completedByOther = current.isPresent() && current.get().status().hasResult()
                && results.findBySimulationId(row.simulationId()).isPresent();
        if (completedByOther) {
            log.info("simulation {}: already completed by another worker; discarding this result", row.simulationId());
            return JobOutcome.OWNERSHIP_LOST;
        }
        log.error("simulation {}: a result row exists but the simulation is {} (invariant broken); not touching it",
                row.simulationId(), current.map(SimulationRow::status).orElse(null));
        return JobOutcome.ERROR;
    }

    // ---------------- 예약·종료 ----------------

    private JobOutcome schedulePoll(SimulationRow row, JobOutcome outcome) {
        QueueUpdateResult r = simulations.schedulePoll(row.simulationId(), row.version(), settings.pollInterval());
        return switch (r.outcome()) {
            case APPLIED -> outcome;
            case DEADLINE_REACHED -> deadlineOutcome(failOnDeadline(row));
            case NOT_OWNED, DEADLINE_NOT_REACHED -> JobOutcome.OWNERSHIP_LOST;
        };
    }

    private JobOutcome retryOrDeadline(SimulationRow row, JobOutcome outcome) {
        QueueUpdateResult r = simulations.scheduleRetry(row, settings.backoff());
        return switch (r.outcome()) {
            case APPLIED -> outcome;
            case DEADLINE_REACHED -> deadlineOutcome(failOnDeadline(row));
            case NOT_OWNED, DEADLINE_NOT_REACHED -> JobOutcome.OWNERSHIP_LOST;
        };
    }

    private QueueUpdateResult failOnDeadline(SimulationRow row) {
        return simulations.failOnDeadline(row.simulationId(), row.version(),
                AiStatusMapper.failedStep(stateOf(row), row.aiJobId() != null),
                ApiErrorCode.AI_TIMEOUT.name(), clock.instant());
    }

    private static JobOutcome deadlineOutcome(QueueUpdateResult r) {
        return switch (r.outcome()) {
            case APPLIED -> JobOutcome.DEADLINE_FAILED;
            case NOT_OWNED -> JobOutcome.OWNERSHIP_LOST;
            // 예약은 deadline이 지났다는데 종료는 아직이라고 함: DB 시계 경계. 상태는 그대로, 다음 claim에서 다시 판단.
            case DEADLINE_REACHED, DEADLINE_NOT_REACHED -> JobOutcome.ERROR;
        };
    }

    private JobOutcome fail(SimulationRow row, ApiErrorCode code, SimulationStep failedStep) {
        ApiErrorCode effective = code != null ? code : ApiErrorCode.SIMULATION_FAILED;
        SimulationState failed = stateOf(row).toFailed(effective.name(), failedStep);
        Optional<SimulationRow> saved = simulations.updateOwnedState(row.simulationId(), row.version(),
                new SimulationStateChange(failed, json.errorJson(effective, row.requestId()), DispatchState.DONE, null,
                        clock.instant()));
        return saved.isPresent() ? JobOutcome.FAILED : JobOutcome.OWNERSHIP_LOST;
    }

    /**
     * I04 UNSUPPORTED 종료. code는 허용 목록 안의 원인(AiStatusMapper가 보장), failedStep은 AI 단계 또는 PREDICT.
     * 결과 행을 만들지 않고, deadline 전(DB 시계)이고 소유자일 때만 바꾼다.
     * deadline이 지났으면 CONTRACT 5장 UNSUPPORTED·FAILED 종료 항목대로 FAILED+AI_TIMEOUT.
     */
    private JobOutcome unsupported(SimulationRow row, ApiErrorCode code, SimulationStep failedStep) {
        SimulationState unsupported = stateOf(row).toUnsupported(code.name(), failedStep);
        QueueUpdateResult r = simulations.finishUnsupported(row.simulationId(), row.version(), unsupported.failedStep(),
                json.errorJson(code, row.requestId()), clock.instant());
        return switch (r.outcome()) {
            case APPLIED -> JobOutcome.UNSUPPORTED;
            case DEADLINE_REACHED -> deadlineOutcome(failOnDeadline(row));
            case NOT_OWNED, DEADLINE_NOT_REACHED -> JobOutcome.OWNERSHIP_LOST;
        };
    }

    /**
     * 원인 없음·허용 목록 밖 I04 UNSUPPORTED의 FAILED 종료. 정상 UNSUPPORTED({@link #unsupported})와 같이 deadline 전(DB 시계)이고
     * 소유자일 때만 바꾸고, deadline이 지났으면 FAILED+AI_TIMEOUT(CONTRACT 5장 UNSUPPORTED·FAILED 종료 항목).
     */
    private JobOutcome failInvalidUnsupported(SimulationRow row, ApiErrorCode code, SimulationStep failedStep) {
        SimulationState failed = stateOf(row).toFailed(code.name(), failedStep);
        QueueUpdateResult r = simulations.failBeforeDeadline(row.simulationId(), row.version(), failed.failedStep(),
                json.errorJson(code, row.requestId()), clock.instant());
        return switch (r.outcome()) {
            case APPLIED -> JobOutcome.FAILED;
            case DEADLINE_REACHED -> deadlineOutcome(failOnDeadline(row));
            case NOT_OWNED, DEADLINE_NOT_REACHED -> JobOutcome.OWNERSHIP_LOST;
        };
    }

    private SimulationState stateOf(SimulationRow row) {
        return new SimulationState(row.status(), row.progress(), row.currentStep(), json.errorCode(row.errorJson()),
                row.failedStep());
    }
}
