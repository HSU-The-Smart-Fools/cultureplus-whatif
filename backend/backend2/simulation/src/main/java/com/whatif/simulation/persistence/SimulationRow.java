package com.whatif.simulation.persistence;

import com.whatif.common.DataMode;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;

import java.time.Instant;
import java.time.LocalDate;

/**
 * simulation 테이블 한 행 (V202610150137__b2_create_simulation.sql). 접수 snapshot + Public 상태 + DB worker 큐.
 *
 * <p>Public 상태 조합(status·progress·currentStep·failedStep·error)은 도메인 SimulationState와 같은 규칙이지만
 * 이 값은 검증하지 않는다. error_jsonb는 객체 JSON이고, SimulationState.errorCode는 그 안의 code를 서비스 계층이 꺼낸다.
 *
 * @param simulationId               simulation_id
 * @param planId                     plan_id (UNIQUE, FK plan)
 * @param idempotencyKey             idempotency_key (UNIQUE, ^[A-Za-z0-9_-]{8,100}$)
 * @param publicRequestHash          public_request_hash. 형식 미확정이라 그대로 저장
 * @param requestId                  request_id. 최초 P06 요청 ID (C3)
 * @param normalizedRequestJson      normalized_request_jsonb (object)
 * @param facilitySnapshotJson       facility_snapshot_jsonb (object)
 * @param acceptedResponseJson       accepted_response_jsonb (object)
 * @param aiRequestJson              ai_request_jsonb (object). 접수 후 변경하지 않는다
 * @param fallbackModelVersionsJson  fallback_model_versions_jsonb (array, C1). 빈 배열 = FALLBACK 불가
 * @param aiJobId                    ai_job_id (nullable, UNIQUE)
 * @param dataMode                   data_mode
 * @param forecastOrigin             forecast_origin (date, 서울 날짜)
 * @param dataSnapshotId             data_snapshot_id
 * @param modelVersion               model_version
 * @param status                     status
 * @param progress                   progress 0~100
 * @param currentStep                current_step (nullable)
 * @param failedStep                 failed_step (nullable, C2)
 * @param errorJson                  error_jsonb (object, nullable)
 * @param createdAt                  created_at
 * @param updatedAt                  updated_at
 * @param deadlineAt                 deadline_at
 * @param dispatchState              dispatch_state (C4)
 * @param attempts                   attempts
 * @param nextAttemptAt              next_attempt_at. 접수 시 즉시 claim 대상이 되도록 보통 createdAt
 * @param leaseUntil                 lease_until (nullable)
 * @param version                    version. 낙관적 잠금 값. 조건부 UPDATE(WHERE version = ?)에 그대로 쓴다
 */
public record SimulationRow(
        String simulationId,
        String planId,
        String idempotencyKey,
        String publicRequestHash,
        String requestId,
        String normalizedRequestJson,
        String facilitySnapshotJson,
        String acceptedResponseJson,
        String aiRequestJson,
        String fallbackModelVersionsJson,
        String aiJobId,
        DataMode dataMode,
        LocalDate forecastOrigin,
        String dataSnapshotId,
        String modelVersion,
        SimulationStatus status,
        int progress,
        SimulationStep currentStep,
        SimulationStep failedStep,
        String errorJson,
        Instant createdAt,
        Instant updatedAt,
        Instant deadlineAt,
        DispatchState dispatchState,
        int attempts,
        Instant nextAttemptAt,
        Instant leaseUntil,
        long version) {
}
