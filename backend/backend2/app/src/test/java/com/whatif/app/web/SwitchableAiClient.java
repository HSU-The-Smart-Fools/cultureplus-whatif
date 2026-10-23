package com.whatif.app.web;

import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.aiclient.dto.AiDtos.ValidateRequest;
import com.whatif.aiclient.dto.AiDtos.ValidateResponse;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * 테스트 전용: 기본은 B1 실제 FixtureInternalAiClient에 그대로 위임하고, 시험이 I02 응답·장애를 바꿔 끼울 수 있다.
 * I02 호출 인자(요청·request_id)를 기록한다.
 */
final class SwitchableAiClient implements InternalAiClient {

    private final InternalAiClient fixture;
    volatile Function<ValidateRequest, ValidateResponse> override;
    final List<ValidateRequest> validateRequests = new CopyOnWriteArrayList<>();
    final List<String> validateRequestIds = new CopyOnWriteArrayList<>();
    final List<String> otherCalls = new CopyOnWriteArrayList<>();

    SwitchableAiClient(InternalAiClient fixture) {
        this.fixture = fixture;
    }

    /** 바꿔 낀 응답 안에서 실제 Fixture의 I02 결과가 필요할 때. */
    ValidateResponse fixtureValidate(ValidateRequest request) {
        return fixture.validate(request, "REQ_FIXTURE");
    }

    int validateCalls() {
        return validateRequests.size();
    }

    void reset() {
        override = null;
        structureOverride = null;
        structureRequests.clear();
        structureRequestIds.clear();
        beforeJobResult = () -> { };
        validateRequests.clear();
        validateRequestIds.clear();
        otherCalls.clear();
    }

    @Override
    public ValidateResponse validate(ValidateRequest request, String requestId) {
        validateRequests.add(request);
        validateRequestIds.add(requestId);
        Function<ValidateRequest, ValidateResponse> o = override;
        return o != null ? o.apply(request) : fixture.validate(request, requestId);
    }

    /** I01 응답을 바꿔 낄 때(null이면 실제 Fixture). */
    volatile Function<AiDtos.StructureRequest, AiDtos.AttributeCandidates> structureOverride;
    final List<AiDtos.StructureRequest> structureRequests = new CopyOnWriteArrayList<>();
    final List<String> structureRequestIds = new CopyOnWriteArrayList<>();

    @Override
    public AiDtos.AttributeCandidates structure(AiDtos.StructureRequest request, String requestId) {
        otherCalls.add("I01");
        structureRequests.add(request);
        structureRequestIds.add(requestId);
        Function<AiDtos.StructureRequest, AiDtos.AttributeCandidates> o = structureOverride;
        return o != null ? o.apply(request) : fixture.structure(request, requestId);
    }

    @Override
    public AiDtos.JobAccepted createJob(AiDtos.JobRequest request, String requestId) {
        otherCalls.add("I03");
        return fixture.createJob(request, requestId);
    }

    @Override
    public AiDtos.JobStatus getJobStatus(String aiJobId, String requestId) {
        otherCalls.add("I04");
        return fixture.getJobStatus(aiJobId, requestId);
    }

    /** I05 호출 시작 시 실행(시험이 worker를 결과 저장 직전에 멈춰 중간 상태를 관찰할 때). */
    volatile Runnable beforeJobResult = () -> { };

    @Override
    public AiDtos.JobResult getJobResult(String aiJobId, String requestId) {
        otherCalls.add("I05");
        beforeJobResult.run();
        return fixture.getJobResult(aiJobId, requestId);
    }

    @Override
    public AiDtos.Health health() {
        return fixture.health();
    }
}
