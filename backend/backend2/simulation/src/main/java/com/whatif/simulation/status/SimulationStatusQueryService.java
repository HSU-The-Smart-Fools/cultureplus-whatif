package com.whatif.simulation.status;

import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.error.ApiException;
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

        StepsCalculator.Steps steps = StepsCalculator.calculate(row.status(), row.currentStep(), row.failedStep());
        if (steps.basis() == StepsCalculator.Basis.PROVISIONAL) {
            log.debug("simulation {}: steps for {} (current_step={}, failed_step={}) use provisional rules (CONTRACT 1.3.1)",
                    row.simulationId(), row.status(), row.currentStep(), row.failedStep());
        }
        return new SimulationStatusView(
                row.simulationId(),
                row.status().name(),
                row.progress(),
                pollAfter.pollAfterMs(row.status()),
                row.currentStep() == null ? null : row.currentStep().name(),
                steps.steps().stream().map(s -> new SimulationStatusView.StepView(s.code().name(), s.status())).toList(),
                error(row),
                row.dataMode().name(),
                OffsetDateTime.ofInstant(row.updatedAt(), SEOUL).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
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
