package com.whatif.wiring.real;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.dto.AiDtos.*;
import com.whatif.aiclient.model.PredictionSemantics;
import com.whatif.common.DataMode;
import com.whatif.common.Issue;
import com.whatif.common.error.ApiErrorCode;

import java.util.List;
import java.util.Objects;

/** Immutable manifest admission before network I/O; transport never falls back to Fixture. */
public final class ManifestAiClient implements InternalAiClient {
    private final InternalAiClient delegate;
    private final RealAiManifest manifest;

    public ManifestAiClient(InternalAiClient delegate, RealAiManifest manifest) {
        this.delegate=Objects.requireNonNull(delegate); this.manifest=Objects.requireNonNull(manifest);
    }
    @Override public AttributeCandidates structure(StructureRequest request,String requestId) {
        AttributeCandidates result=delegate.structure(request,requestId);
        if(result.dataMode()!=DataMode.REAL || !result.attributes().isEmpty()) throw invalid();
        return result;
    }
    @Override public ValidateResponse validate(ValidateRequest request,String requestId) {
        if(request.dataMode()!=DataMode.REAL) throw invalid();
        String rejection=manifest.rejection(request.simulationRequest(),request.forecastOrigin());
        if(rejection==null && (request.confirmedAttributes()==null || !request.confirmedAttributes().isEmpty())) rejection="OUT_OF_SUPPORTED_RANGE";
        if(rejection!=null) {
            boolean supported=request.simulationRequest()!=null && manifest.capabilities().containsKey(request.simulationRequest().facilityId());
            return new ValidateResponse(supported,false,manifest.snapshotId(),manifest.modelVersion(),List.of(),List.of(),List.of(),
                    List.of(new Issue(rejection,"시설 또는 입력 조건이 로컬 Manifest 지원 범위 밖입니다.","simulation_request")),DataMode.REAL);
        }
        ValidateResponse result=delegate.validate(request,requestId);
        if(result.dataMode()!=DataMode.REAL || (result.predictable() && (!result.facilitySupported()
                || !manifest.modelVersion().equals(result.modelVersion()) || !manifest.snapshotId().equals(result.dataSnapshotId())
                || !result.fallbackModelVersions().isEmpty()))) throw invalid();
        return result;
    }
    @Override public JobAccepted createJob(JobRequest request,String requestId) {
        if(request.dataMode()!=DataMode.REAL || !manifest.modelVersion().equals(request.modelVersion())
                || !manifest.snapshotId().equals(request.dataSnapshotId())) throw invalid();
        String rejection=manifest.rejection(request.simulationRequest(),request.forecastOrigin());
        if(rejection!=null) throw new AiClientException(ApiErrorCode.valueOf(rejection),rejection,false,"Manifest rejected AI job input",null);
        if(request.confirmedAttributes()==null || !request.confirmedAttributes().isEmpty())
            throw new AiClientException(ApiErrorCode.OUT_OF_SUPPORTED_RANGE,null,false,"Attributes are not supported",null);
        return delegate.createJob(request,requestId);
    }
    @Override public JobStatus getJobStatus(String aiJobId,String requestId) { return delegate.getJobStatus(aiJobId,requestId); }
    @Override public JobResult getJobResult(String aiJobId,String requestId) {
        JobResult result=delegate.getJobResult(aiJobId,requestId);
        if(result.dataMode()!=DataMode.REAL || !"COMPLETED".equals(result.status()) || !PredictionSemantics.official(result.prediction())
                || !manifest.modelVersion().equals(result.prediction().get("model_version"))
                || !manifest.snapshotId().equals(result.prediction().get("data_snapshot_id"))
                || !manifest.matchesFeatureRuns(result.prediction().get("scenario_runs"))
                || !manifest.matchesSourceCutoffs(result.prediction().get("source_cutoffs"))) throw invalid();
        return result;
    }
    @Override public Health health() {
        Health result=delegate.health();
        if(result.dataMode()!=DataMode.REAL || !manifest.modelVersion().equals(result.modelVersion())) throw invalid();
        return result;
    }
    private static AiClientException invalid() {
        return new AiClientException(ApiErrorCode.AI_RESPONSE_INVALID,null,false,"AI response/request differs from trusted REAL manifest",null);
    }
}
