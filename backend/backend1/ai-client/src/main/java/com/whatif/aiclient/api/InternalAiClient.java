package com.whatif.aiclient.api;

import com.whatif.aiclient.dto.AiDtos.AttributeCandidates;
import com.whatif.aiclient.dto.AiDtos.Health;
import com.whatif.aiclient.dto.AiDtos.JobAccepted;
import com.whatif.aiclient.dto.AiDtos.JobRequest;
import com.whatif.aiclient.dto.AiDtos.JobResult;
import com.whatif.aiclient.dto.AiDtos.JobStatus;
import com.whatif.aiclient.dto.AiDtos.StructureRequest;
import com.whatif.aiclient.dto.AiDtos.ValidateRequest;
import com.whatif.aiclient.dto.AiDtos.ValidateResponse;

/**
 * [인터페이스 4/5] FastAPI 내부 API(I01~I05, H01) 호출. 실패는 AiClientException.
 * requestId는 공통 request_id를 AI로 전파하기 위한 값(null 금지).
 * 구현이 지킬 것: AI_BASE_URL·X-Internal-Api-Key는 설정에서, connect 2s / read 5s(I01만 30s) 기본값,
 * 응답은 스키마 검증 후 반환(불일치 → AI_RESPONSE_INVALID). 재시도는 호출자(B2 worker)가 retryable로 판단.
 * TODO(B1, 4주차 HttpInternalAiClient): AI 응답의 모르는 키·파싱 실패(JSON 오류, 타입 불일치, 명시적 null 위반)는
 *   AiClientException(AI_RESPONSE_INVALID)로 매핑한다. 앱 전역 JsonMapper가 FAIL_ON_UNKNOWN_PROPERTIES=true(wiring JacksonStrictConfig)라
 *   그 예외가 400 VALIDATION_ERROR로 새어 나가지 않도록 클라이언트 안에서 잡아 바꾼다.
 */
public interface InternalAiClient {
    AttributeCandidates structure(StructureRequest request, String requestId);   // I01
    ValidateResponse validate(ValidateRequest request, String requestId);        // I02
    JobAccepted createJob(JobRequest request, String requestId);                 // I03 (simulation_id 멱등)
    JobStatus getJobStatus(String aiJobId, String requestId);                    // I04
    JobResult getJobResult(String aiJobId, String requestId);                    // I05
    Health health();                                                             // H01
}
