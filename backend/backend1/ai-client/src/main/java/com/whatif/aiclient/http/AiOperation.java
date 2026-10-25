package com.whatif.aiclient.http;

import java.time.Duration;

/** 내부 AI API 6개(openapi_v1.3 paths). 성공 상태 코드와 응답 스키마는 계약 그대로. */
enum AiOperation {
    I01("POST", "/internal/ai/v1/plans/structure", 200, "AIAttributeCandidates"),
    I02("POST", "/internal/ai/v1/simulations/validate", 200, "AIValidateResponse"),
    I03("POST", "/internal/ai/v1/simulation-jobs", 202, "AIJobAccepted"),
    I04("GET", "/internal/ai/v1/simulation-jobs/{ai_job_id}/status", 200, "AIJobStatus"),
    I05("GET", "/internal/ai/v1/simulation-jobs/{ai_job_id}/result", 200, "AIJobResult"),
    H01("GET", "/internal/health", 200, "Health");

    final String method;
    final String path;
    final int successStatus;
    final String responseSchema;

    AiOperation(String method, String path, int successStatus, String responseSchema) {
        this.method = method;
        this.path = path;
        this.successStatus = successStatus;
        this.responseSchema = responseSchema;
    }

    /**
     * 일시 장애(timeout·연결 실패·5xx)를 retryable=true로 알리는 것은 I04·I05뿐이다.
     * I03 생성은 자동 재시도하지 않고(AiClientException 주석), I01·I02는 사용자 요청 안에서 바로 오류로 돌려준다.
     */
    boolean transientRetryable() { return this == I04 || this == I05; }

    Duration readTimeout(AiClientSettings s) { return this == I01 ? s.structureReadTimeout() : s.readTimeout(); }
}
