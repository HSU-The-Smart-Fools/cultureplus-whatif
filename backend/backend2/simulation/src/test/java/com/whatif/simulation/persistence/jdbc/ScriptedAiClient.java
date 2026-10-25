package com.whatif.simulation.persistence.jdbc;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.aiclient.dto.AiDtos.JobAccepted;
import com.whatif.aiclient.dto.AiDtos.JobRequest;
import com.whatif.aiclient.dto.AiDtos.JobStatus;
import com.whatif.aiclient.dto.AiDtos.Step;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * B2 테스트 전용 AI 클라이언트(I03·I04만). 응답·예외를 테스트가 정하고 호출을 기록한다. 운영 코드에서는 쓰지 않는다.
 * 기본 I03은 simulation_id마다 같은 ai_job_id(JOB_ + simulation_id)를 준다(멱등 AI 흉내).
 */
final class ScriptedAiClient implements InternalAiClient {

    volatile Function<JobRequest, JobAccepted> onCreate = r ->
            new JobAccepted("JOB_" + r.simulationId(), r.simulationId(), "ACCEPTED", r.dataSnapshotId(), r.modelVersion(),
                    r.dataMode());
    volatile Function<String, JobStatus> onStatus = jobId -> status(jobId, "QUEUED", 0);
    /** I05. 기본: 결과 아직 없음(I05 409 RESULT_NOT_READY의 B1 AiErrorMapper 전달값, CONTRACT 8장 O-10 잠정 규칙). */
    volatile Function<String, AiDtos.JobResult> onResult = jobId -> {
        throw new AiClientException(ApiErrorCode.AI_UNAVAILABLE, "RESULT_NOT_READY", true, "I05 HTTP 409 RESULT_NOT_READY", null);
    };
    /** 모든 호출 시작 시 실행(트랜잭션 상태 확인, 잠시 멈추기 등). */
    volatile Runnable duringCall = () -> { };

    final Map<String, AtomicInteger> createCalls = new ConcurrentHashMap<>();
    final Map<String, AtomicInteger> statusCalls = new ConcurrentHashMap<>();
    final Map<String, AtomicInteger> resultCalls = new ConcurrentHashMap<>();
    final List<JobRequest> createRequests = new CopyOnWriteArrayList<>();
    final List<String> requestIds = new CopyOnWriteArrayList<>();

    static JobStatus status(String jobId, String status, int progress, Step... steps) {
        String simulationId = jobId.startsWith("JOB_") ? jobId.substring(4) : null;
        return new JobStatus(jobId, simulationId, status, progress, List.of(steps), null);
    }

    static Step step(String code, String status) {
        return new Step(code, status);
    }

    int creates(String simulationId) {
        AtomicInteger n = createCalls.get(simulationId);
        return n == null ? 0 : n.get();
    }

    int statuses(String jobId) {
        AtomicInteger n = statusCalls.get(jobId);
        return n == null ? 0 : n.get();
    }

    int results(String jobId) {
        AtomicInteger n = resultCalls.get(jobId);
        return n == null ? 0 : n.get();
    }

    int totalCalls() {
        return createCalls.values().stream().mapToInt(AtomicInteger::get).sum()
                + statusCalls.values().stream().mapToInt(AtomicInteger::get).sum()
                + resultCalls.values().stream().mapToInt(AtomicInteger::get).sum();
    }

    @Override
    public JobAccepted createJob(JobRequest request, String requestId) {
        createCalls.computeIfAbsent(request.simulationId(), k -> new AtomicInteger()).incrementAndGet();
        createRequests.add(request);
        requestIds.add(requestId);
        duringCall.run();
        return onCreate.apply(request);
    }

    @Override
    public JobStatus getJobStatus(String aiJobId, String requestId) {
        statusCalls.computeIfAbsent(aiJobId, k -> new AtomicInteger()).incrementAndGet();
        requestIds.add(requestId);
        duringCall.run();
        return onStatus.apply(aiJobId);
    }

    @Override
    public AiDtos.AttributeCandidates structure(AiDtos.StructureRequest request, String requestId) {
        throw new UnsupportedOperationException("not used by the worker");
    }

    @Override
    public AiDtos.ValidateResponse validate(AiDtos.ValidateRequest request, String requestId) {
        throw new UnsupportedOperationException("not used by the worker");
    }

    @Override
    public AiDtos.JobResult getJobResult(String aiJobId, String requestId) {
        resultCalls.computeIfAbsent(aiJobId, k -> new AtomicInteger()).incrementAndGet();
        requestIds.add(requestId);
        duringCall.run();
        return onResult.apply(aiJobId);
    }

    @Override
    public AiDtos.Health health() {
        throw new UnsupportedOperationException("not used by the worker");
    }
}
