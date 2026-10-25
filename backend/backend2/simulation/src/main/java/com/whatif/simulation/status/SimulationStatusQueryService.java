package com.whatif.simulation.status;

import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.error.ApiException;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.domain.simulation.UnsupportedCause;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * P07 GET /api/v1/simulations/{simulation_id}/status. 읽기 전용: DB를 바꾸지 않고 AI·worker를 부르지 않는다.
 *
 * <ul>
 *   <li>없음 → 404 SIMULATION_NOT_FOUND</li>
 *   <li>status·progress·current_step·data_mode: 저장값 그대로 (새 Public 상태 없음)</li>
 *   <li>steps: {@link StepsCalculator} (확정/잠정 규칙 분리)</li>
 *   <li>poll_after_ms: {@link PollAfterPolicy}</li>
 *   <li>error: 저장된 error_jsonb 그대로(원인 code, 최초 P06 request_id). 이 조회 요청의 X-Request-Id와는 다르다(C3).
 *       openapi 필수 키(code·message·field·details·request_id) 외 키는 내보내지 않는다. 필수 키가 없으면 B2 저장
 *       불변식 위반이라 값을 만들어 채우지 않고 500 INTERNAL_ERROR.</li>
 *   <li>예외(O-05 기존 행): 원인이 없거나 허용 목록 밖인 UNSUPPORTED 행은 FAILED + error.code AI_RESPONSE_INVALID
 *       (failed_step PREDICT, 저장값과 관계없음)로 보인다. DB 행은 바꾸지 않는다.</li>
 *   <li>updated_at: 저장값을 +09:00으로</li>
 * </ul>
 */
public final class SimulationStatusQueryService {

    private static final Logger log = LoggerFactory.getLogger(SimulationStatusQueryService.class);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final List<String> ERROR_KEYS = List.of("code", "message", "field", "details", "request_id");

    private final SimulationRepository simulations;
    private final PollAfterPolicy pollAfter;
    private final JsonMapper json = JsonMapper.builder().build();

    public SimulationStatusQueryService(SimulationRepository simulations, PollAfterPolicy pollAfter) {
        this.simulations = Objects.requireNonNull(simulations, "simulations");
        this.pollAfter = Objects.requireNonNull(pollAfter, "pollAfter");
    }

    public SimulationStatusView find(String simulationId) {
        SimulationRow row = simulations.findById(simulationId)
                .orElseThrow(() -> new ApiException(ApiErrorCode.SIMULATION_NOT_FOUND,
                        ApiErrorCode.SIMULATION_NOT_FOUND.name(), "simulation_id", Map.of()));

        SimulationStatus status = row.status();
        SimulationStep failedStep = row.failedStep();
        JsonNode error;
        if (status == SimulationStatus.UNSUPPORTED && !UnsupportedCause.isAllowed(storedCode(row))) {
            // O-05 기존 행: 원인 없이(1.3.1 이전) 또는 허용 목록 밖 원인으로 저장된 UNSUPPORTED는 FAILED + AI_RESPONSE_INVALID로
            // 보인다. DB 행은 바꾸지 않고 조회 때만 변환한다. 다른 원인 코드로 대체하지 않는다.
            log.warn("simulation {} is UNSUPPORTED without an allowed cause (stored code {}); showing FAILED + {}",
                    row.simulationId(), storedCode(row), ApiErrorCode.AI_RESPONSE_INVALID);
            status = SimulationStatus.FAILED;
            failedStep = UnsupportedCause.DEFAULT_FAILED_STEP;   // O-05 기존 행은 저장된 failed_step과 관계없이 PREDICT
            error = invalidCauseError(row);
        } else {
            error = error(row);
        }

        StepsCalculator.Steps steps = StepsCalculator.calculate(status, row.currentStep(), failedStep);
        if (steps.basis() == StepsCalculator.Basis.PROVISIONAL) {
            log.debug("simulation {}: steps for {} (current_step={}, failed_step={}) use provisional rules (CONTRACT 1.3.1)",
                    row.simulationId(), status, row.currentStep(), failedStep);
        }
        return new SimulationStatusView(
                row.simulationId(),
                status.name(),
                row.progress(),
                pollAfter.pollAfterMs(status),
                row.currentStep() == null ? null : row.currentStep().name(),
                steps.steps().stream().map(s -> new SimulationStatusView.StepView(s.code().name(), s.status())).toList(),
                error,
                row.dataMode().name(),
                OffsetDateTime.ofInstant(row.updatedAt(), SEOUL).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
    }

    /** 저장된 error_jsonb의 code. 없거나 문자열이 아니면 null. */
    private String storedCode(SimulationRow row) {
        if (row.errorJson() == null) {
            return null;
        }
        JsonNode code = json.readTree(row.errorJson()).get("code");
        return code != null && code.isString() ? code.asString() : null;
    }

    /** O-05 기존 행 변환용 error. worker가 저장하는 error_jsonb와 같은 형식, request_id는 최초 P06 요청 ID(C3). */
    private JsonNode invalidCauseError(SimulationRow row) {
        ObjectNode out = json.createObjectNode();
        out.put("code", ApiErrorCode.AI_RESPONSE_INVALID.name());
        out.put("message", ApiErrorCode.AI_RESPONSE_INVALID.name());
        out.putNull("field");
        out.set("details", json.createObjectNode());
        out.put("request_id", row.requestId());
        return out;
    }

    private JsonNode error(SimulationRow row) {
        if (row.errorJson() == null) {
            return null;
        }
        JsonNode stored = json.readTree(row.errorJson());
        Set<String> present = new java.util.HashSet<>();
        stored.propertyNames().forEach(present::add);
        if (!present.containsAll(ERROR_KEYS)) {
            log.error("simulation {}: stored error_jsonb lacks required ApiError keys {} (has {})",
                    row.simulationId(), ERROR_KEYS, present);
            throw new ApiException(ApiErrorCode.INTERNAL_ERROR);
        }
        ObjectNode out = json.createObjectNode();
        ERROR_KEYS.forEach(k -> out.set(k, stored.get(k)));
        return out;
    }
}
