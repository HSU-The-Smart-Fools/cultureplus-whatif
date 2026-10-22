package com.whatif.simulation.worker;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.dto.AiDtos.JobAccepted;
import com.whatif.aiclient.dto.AiDtos.JobRequest;
import com.whatif.aiclient.dto.AiDtos.JobStatus;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.SimulationState;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.QueueUpdateResult;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationRow;
import com.whatif.simulation.persistence.SimulationStateChange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.util.Optional;
import java.util.Set;

/**
 * claim한 작업 하나를 처리한다. 모든 DB 갱신은 한 문장짜리 소유자 조건부 UPDATE(auto-commit)라
 * AI 네트워크 호출 동안 DB 트랜잭션·행 잠금을 잡지 않는다(CONTRACT 42행). 갱신이 0건이면 소유권을 잃은 것이므로 손을 뗀다.
 *
 * <p>흐름: deadline 확인 → ai_job_id 없으면 I03(dispatch), 있으면 I04(poll) → 상태 반영 → 폴링·재시도 예약 또는 종료.
 * I05 결과 조회·저장은 다음 단계라 COMPLETED/FALLBACK은 RUNNING + SAVE_RESULT로 두고 계속 폴링한다(deadline이 상한).
 */
final class SimulationJobProcessor {

    private static final Logger log = LoggerFactory.getLogger(SimulationJobProcessor.class);

    /** I04/I05 없는 Job (AiClientException.aiCode). CONTRACT 55행: FAILED, 새 Job으로 대체하지 않음. */
    static final String AI_JOB_NOT_FOUND = "AI_JOB_NOT_FOUND";
    private static final Set<String> ACCEPTED_STATUSES = Set.of("ACCEPTED", "QUEUED", "RUNNING");

    private final SimulationRepository simulations;
    private final InternalAiClient ai;
    private final AiJson json;
    private final WorkerSettings settings;
    private final Clock clock;

    SimulationJobProcessor(SimulationRepository simulations, InternalAiClient ai, AiJson json, WorkerSettings settings,
                           Clock clock) {
        this.simulations = simulations;
        this.ai = ai;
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

        // 보내기 직전에 소유권을 DB에서 다시 확인하고 I03 동안 lease를 보장한다(늦은 worker의 중복 전송 방지).
        Optional<SimulationRow> owned = simulations.renewLease(claimed.simulationId(), claimed.version(), settings.lease());
        if (owned.isEmpty()) {
            return JobOutcome.OWNERSHIP_LOST;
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
        if (code == ApiErrorCode.IDEMPOTENCY_CONFLICT || !settings.i03ResendAllowed()) {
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
            case WAIT_FOR_RESULT -> d.newState().equals(stateOf(row))
                    ? schedulePoll(row, JobOutcome.WAITING_FOR_RESULT)
                    : updateThenPoll(row, d.newState(), JobOutcome.WAITING_FOR_RESULT);
            case FAIL -> fail(row, d.failCode(), d.failedStep());
            case UNSUPPORTED_DEFERRED -> {
                log.warn("simulation {}: AI reported UNSUPPORTED; policy not decided yet (CONTRACT 1.3.1), keep polling",
                        row.simulationId());
                yield schedulePoll(row, JobOutcome.UNSUPPORTED_DEFERRED);
            }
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

    private SimulationState stateOf(SimulationRow row) {
        return new SimulationState(row.status(), row.progress(), row.currentStep(), json.errorCode(row.errorJson()),
                row.failedStep());
    }
}
