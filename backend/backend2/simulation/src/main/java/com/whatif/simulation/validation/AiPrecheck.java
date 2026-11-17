package com.whatif.simulation.validation;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.dto.AiDtos.ValidateRequest;
import com.whatif.aiclient.dto.AiDtos.ValidateResponse;
import com.whatif.common.DataMode;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.error.ApiException;

import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;

/**
 * I02 AI 사전 검증 호출(P05와 P06 접수 재검증이 같이 쓴다). DB에 쓰지 않고 트랜잭션도 열지 않는다.
 *
 * <ul>
 *   <li>요청: 정규화 Scenario + 해소된 confirmed_attributes 객체 + 서버가 정한 forecast_origin·data_mode (examples/12)</li>
 *   <li>request_id는 Public 요청의 request_id를 그대로 AI로 전파한다(CONTRACT 8장 request_id 항목).</li>
 *   <li>AI 오류는 B1 AiClientException.code로 공개 오류를 만든다: AI_UNAVAILABLE·AI_RESPONSE_INVALID 502, AI_TIMEOUT 504
 *       (CONTRACT 4장 admission I02 장애 항목). 예외 메시지는 응답에 넣지 않는다.</li>
 *   <li>응답 최소 검증: data_mode가 요청과 같고, 배열이 있으며, predictable=true면 snapshot·model이 있어야 한다.
 *       어긋나면 502 AI_RESPONSE_INVALID. 그 밖의 값은 고치지 않는다.</li>
 * </ul>
 */
public final class AiPrecheck {

    private final InternalAiClient ai;

    public AiPrecheck(InternalAiClient ai) {
        this.ai = Objects.requireNonNull(ai, "ai");
    }
    public boolean synchronous(){return ai instanceof com.whatif.aiclient.api.SynchronousAiClient;}
    public String synchronousContract(){return ai instanceof com.whatif.aiclient.api.SynchronousAiClient sync?sync.outputContract():null;}

    public ValidateResponse validate(PreparedScenario prepared, LocalDate forecastOrigin, DataMode dataMode,
                                     String requestId) {
        ValidateRequest request = new ValidateRequest(prepared.normalized(), prepared.confirmedAttributes(),
                forecastOrigin, dataMode);
        ValidateResponse response;
        try {
            response = ai.validate(request, requestId);
        } catch (AiClientException e) {
            ApiErrorCode code = e.code() != null ? e.code() : ApiErrorCode.AI_UNAVAILABLE;
            throw new ApiException(code, code.name(), null, Map.of());
        }
        if (!isWellFormed(response, dataMode)) {
            throw new ApiException(ApiErrorCode.AI_RESPONSE_INVALID, ApiErrorCode.AI_RESPONSE_INVALID.name(), null,
                    Map.of());
        }
        return response;
    }

    private static boolean isWellFormed(ValidateResponse r, DataMode dataMode) {
        return r != null
                && r.dataMode() == dataMode
                && r.inputs() != null && r.warnings() != null && r.issues() != null
                && r.fallbackModelVersions() != null
                && (!r.predictable() || (notBlank(r.dataSnapshotId()) && notBlank(r.modelVersion())));
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
