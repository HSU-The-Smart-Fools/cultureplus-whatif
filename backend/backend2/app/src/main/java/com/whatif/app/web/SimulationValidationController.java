package com.whatif.app.web;

import com.whatif.scenario.model.ScenarioInput;
import com.whatif.simulation.validation.ScenarioValidationService;
import com.whatif.simulation.validation.ValidationResponse;
import com.whatif.wiring.web.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * P05 HTTP 어댑터. 처리 규칙은 simulation의 {@link ScenarioValidationService}에 있다.
 * app 모듈에 두는 이유: simulation은 :wiring에 의존하지 않으므로, B1 RequestIdFilter(request_id)를 여기서 꺼내 넘긴다.
 * 본문 파싱(snake_case, 모르는 키·명시적 null 400)과 오류 응답(ApiError, request_id)은 B1 wiring이 맡는다.
 */
@RestController
public class SimulationValidationController {

    private final ScenarioValidationService validation;

    public SimulationValidationController(ScenarioValidationService validation) {
        this.validation = validation;
    }

    @PostMapping(path = "/api/v1/simulations/validate", consumes = "application/json", produces = "application/json")
    public ValidationResponse validate(@RequestBody ScenarioInput input, HttpServletRequest request) {
        return validation.validate(input, RequestIdFilter.current(request));
    }
}
