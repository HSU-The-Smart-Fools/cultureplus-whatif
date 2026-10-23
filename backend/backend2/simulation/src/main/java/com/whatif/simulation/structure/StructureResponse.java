package com.whatif.simulation.structure;

import com.whatif.aiclient.dto.AiDtos.Attribute;

import java.util.List;

/**
 * P04 응답 (openapi StructureResponse, examples/05). 후보는 B1 Attribute DTO 그대로(status=SUGGESTED, 자동 확정 없음).
 * JSON 키는 앱 전역 SNAKE_CASE로 snake_case가 된다.
 */
public record StructureResponse(
        String dictionaryVersion,
        List<Attribute> attributes,
        String dataMode,
        String planId,
        int planVersion) {

    public StructureResponse {
        attributes = List.copyOf(attributes);
    }
}
