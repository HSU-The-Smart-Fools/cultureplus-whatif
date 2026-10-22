package com.whatif.app.web;

import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.error.ApiException;
import com.whatif.simulation.status.SimulationStatusQueryService;
import com.whatif.simulation.status.SimulationStatusView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** P07 HTTP 어댑터. 오류 응답(ApiError, request_id)은 B1 ApiExceptionHandler가 만든다. */
@RestController
public class SimulationStatusController {

    private final SimulationStatusQueryService status;

    public SimulationStatusController(SimulationStatusQueryService status) {
        this.status = status;
    }

    @GetMapping(path = "/api/v1/simulations/{simulation_id}/status", produces = "application/json")
    public SimulationStatusView status(@PathVariable("simulation_id") String simulationId) {
        if (simulationId.length() > 100) {   // openapi path parameter maxLength 100
            throw new ApiException(ApiErrorCode.VALIDATION_ERROR, ApiErrorCode.VALIDATION_ERROR.name(), "simulation_id",
                    Map.of());
        }
        return status.find(simulationId);
    }
}
