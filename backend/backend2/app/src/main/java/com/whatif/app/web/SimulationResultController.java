package com.whatif.app.web;

import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.error.ApiException;
import com.whatif.simulation.result.SimulationResultQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.util.Map;

/**
 * P08 HTTP 어댑터. 저장된 SimulationResult를 JSON 트리로 돌려준다(문자열로 이중 인코딩하지 않음).
 * 오류 응답(ApiError, request_id)은 B1 ApiExceptionHandler가 만든다.
 */
@RestController
public class SimulationResultController {

    private final SimulationResultQueryService results;

    public SimulationResultController(SimulationResultQueryService results) {
        this.results = results;
    }

    @GetMapping(path = "/api/v1/simulations/{simulation_id}/result", produces = "application/json")
    public JsonNode result(@PathVariable("simulation_id") String simulationId) {
        if (simulationId.length() > 100) {   // openapi path parameter maxLength 100
            throw new ApiException(ApiErrorCode.VALIDATION_ERROR, ApiErrorCode.VALIDATION_ERROR.name(), "simulation_id",
                    Map.of());
        }
        return results.find(simulationId);
    }
}
