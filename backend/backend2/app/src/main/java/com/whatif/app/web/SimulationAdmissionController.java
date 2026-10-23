package com.whatif.app.web;

import com.whatif.scenario.model.ScenarioInput;
import com.whatif.simulation.admission.SimulationAccepted;
import com.whatif.simulation.admission.SimulationAdmissionService;
import com.whatif.wiring.web.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * P06 HTTP 어댑터. 처리 규칙은 simulation의 {@link SimulationAdmissionService}에 있다.
 * Idempotency-Key 헤더가 없으면 B1 ApiExceptionHandler가 400(field=Idempotency-Key)으로 바꾼다.
 * 신규 접수와 같은 key의 재전송 모두 202 + 최초 SimulationAccepted.
 */
@RestController
public class SimulationAdmissionController {

    private final SimulationAdmissionService admission;

    public SimulationAdmissionController(SimulationAdmissionService admission) {
        this.admission = admission;
    }

    @PostMapping(path = "/api/v1/simulations", consumes = "application/json", produces = "application/json")
    public ResponseEntity<SimulationAccepted> create(@RequestHeader("Idempotency-Key") String idempotencyKey,
                                                     @RequestBody ScenarioInput input, HttpServletRequest request) {
        SimulationAccepted accepted = admission.admit(idempotencyKey, input, RequestIdFilter.current(request));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(accepted);
    }
}
