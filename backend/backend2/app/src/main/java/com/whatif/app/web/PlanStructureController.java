package com.whatif.app.web;

import com.whatif.aiclient.dto.AiDtos.StructureRequest;
import com.whatif.simulation.structure.StructureResponse;
import com.whatif.simulation.structure.StructureService;
import com.whatif.wiring.web.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * P04 HTTP 어댑터. 요청 본문은 B1 StructureRequest DTO(openapi StructureRequest = I01 요청 스키마)를 그대로 쓴다.
 * 본문 파싱(snake_case, 모르는 키·타입 오류 400)과 오류 응답(ApiError, request_id)은 B1 wiring이 맡는다.
 */
@RestController
public class PlanStructureController {

    private final StructureService structure;

    public PlanStructureController(StructureService structure) {
        this.structure = structure;
    }

    @PostMapping(path = "/api/v1/plans/structure", consumes = "application/json", produces = "application/json")
    public StructureResponse structure(@RequestBody StructureRequest input, HttpServletRequest request) {
        return structure.structure(input, RequestIdFilter.current(request));
    }
}
