package com.whatif.simulation.result;

import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.error.ApiException;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.UnsupportedCause;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationResultRepository;
import com.whatif.simulation.persistence.SimulationResultRow;
import com.whatif.simulation.persistence.SimulationRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * P08 GET /api/v1/simulations/{simulation_id}/result (CONTRACT 5장 결과 저장·P08 응답 항목). 읽기 전용: DB를 바꾸지 않고, AI를 부르지 않으며,
 * 결과를 다시 계산하거나 시설·Plan을 다시 조회해 고치지 않는다. 저장된 public_result_jsonb를 그대로 돌려준다.
 *
 * <ul>
 *   <li>없음 → 404 SIMULATION_NOT_FOUND</li>
 *   <li>QUEUED·RUNNING → 409 RESULT_NOT_READY (examples/19)</li>
 *   <li>COMPLETED·FALLBACK → 200 + 저장된 SimulationResult. 결과 행이 없으면 불변식 위반 → 500 INTERNAL_ERROR(가짜 결과 없음)</li>
 *   <li>UNSUPPORTED → 422 + 저장된 원인 코드(허용 목록 안). 원인 없음·목록 밖 → 500 SIMULATION_FAILED(O-05 기존 행 조회 시 변환)</li>
 *   <li>FAILED → 500 SIMULATION_FAILED. 원인(AI_TIMEOUT 등)은 P07 status.error에 보존되고 여기서는 502/504를 섞지 않는다</li>
 * </ul>
 */
public final class SimulationResultQueryService {

    private static final Logger log = LoggerFactory.getLogger(SimulationResultQueryService.class);

    private final SimulationRepository simulations;
    private final SimulationResultRepository results;
    /** 숫자 표기를 그대로 두려고 소수는 BigDecimal로 읽는다(재계산·반올림 없음). */
    private final JsonMapper json = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    /** LG U+ 기반 참고 분석의 외부 공개 여부. 응답할 때만 적용하고 DB는 바꾸지 않는다. */
    private final LgInsightPublication lgPublication;

    /** 공개 허가 확인 전 기본값: LG U+ 기반 참고 분석을 P08에서 숨긴다. */
    public SimulationResultQueryService(SimulationRepository simulations, SimulationResultRepository results) {
        this(simulations, results, new LgInsightPublication(false));
    }

    public SimulationResultQueryService(SimulationRepository simulations, SimulationResultRepository results,
                                        LgInsightPublication lgPublication) {
        this.simulations = Objects.requireNonNull(simulations, "simulations");
        this.results = Objects.requireNonNull(results, "results");
        this.lgPublication = Objects.requireNonNull(lgPublication, "lgPublication");
    }

    public JsonNode find(String simulationId) {
        SimulationRow simulation = simulations.findById(simulationId)
                .orElseThrow(() -> new ApiException(ApiErrorCode.SIMULATION_NOT_FOUND,
                        ApiErrorCode.SIMULATION_NOT_FOUND.name(), "simulation_id", Map.of()));
        SimulationStatus status = simulation.status();
        return switch (status) {
            case QUEUED, RUNNING -> throw new ApiException(ApiErrorCode.RESULT_NOT_READY);
            case COMPLETED, FALLBACK -> storedResult(simulation);
            case UNSUPPORTED -> throw new ApiException(unsupportedCode(simulation));
            case FAILED -> throw new ApiException(ApiErrorCode.SIMULATION_FAILED);
        };
    }

    private JsonNode storedResult(SimulationRow simulation) {
        // 결과 INSERT와 완료 전환은 한 트랜잭션이므로 완료 상태를 읽었다면 결과 행도 커밋돼 있다.
        Optional<SimulationResultRow> row = results.findBySimulationId(simulation.simulationId());
        if (row.isEmpty()) {
            log.error("simulation {} is {} but has no simulation_result row (invariant broken)",
                    simulation.simulationId(), simulation.status());
            throw new ApiException(ApiErrorCode.INTERNAL_ERROR);
        }
        try {
            JsonNode saved=json.readTree(row.get().publicResultJson());
            PublicResultContract.requireValid(saved);
            JsonNode identity=LocalPythonTestResult.isLocal(saved.path("contract_version").asString())
                    ? saved.get("compatibility_result") : saved;
            if(!simulation.simulationId().equals(identity.get("simulation_id").asString())
                    || !simulation.status().name().equals(identity.get("status").asString())
                    || !simulation.dataMode().name().equals(identity.get("data_mode").asString()))
                throw new IllegalArgumentException("Stored result envelope mismatch");
            return lgPublication.apply(saved);   // 저장 검증을 통과한 결과에서 비공개 블록만 빼서 응답(DB 불변)
        } catch(RuntimeException e) {
            log.error("simulation {}: stored public result rejected (unsupported version, schema or envelope)",simulation.simulationId());
            throw new ApiException(ApiErrorCode.INTERNAL_ERROR);
        }
    }

    /**
     * UNSUPPORTED의 422 error.code = 저장된 status.error.code(허용 목록 안일 때만, 기본값 없음). 원인이 없거나(1.3.1 이전 행)
     * 목록 밖이면 P07이 FAILED + AI_RESPONSE_INVALID로 보이므로 P08도 FAILED와 같은 500 SIMULATION_FAILED(O-05 기존 행).
     * DB 행은 바꾸지 않는다.
     */
    private ApiErrorCode unsupportedCode(SimulationRow simulation) {
        String stored = null;
        if (simulation.errorJson() != null) {
            JsonNode code = json.readTree(simulation.errorJson()).get("code");
            stored = code != null && code.isString() ? code.asString() : null;
        }
        if (UnsupportedCause.isAllowed(stored)) {
            return ApiErrorCode.valueOf(stored);
        }
        log.warn("simulation {} is UNSUPPORTED without an allowed cause (stored code {}); answering as FAILED",
                simulation.simulationId(), stored);
        return ApiErrorCode.SIMULATION_FAILED;
    }
}
