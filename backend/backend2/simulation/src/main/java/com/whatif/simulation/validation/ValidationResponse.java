package com.whatif.simulation.validation;

import com.whatif.aiclient.dto.AiDtos.InputApplication;
import com.whatif.common.DataMode;
import com.whatif.common.Issue;

import java.util.List;

/**
 * P05 응답 (openapi ValidationResponse, examples/07·24). JSON 키는 앱 전역 SNAKE_CASE 설정으로 snake_case가 된다.
 * 빈 배열도 []로 내보낸다(CONTRACT 1장 P05 판정 항목). data_snapshot_id·model_version만 null 가능.
 */
public record ValidationResponse(
        boolean valid,
        boolean facilitySupported,
        boolean predictable,
        DataMode dataMode,
        String dataSnapshotId,
        String modelVersion,
        List<InputApplication> inputs,
        List<Issue> warnings,
        List<Issue> issues) {

    public ValidationResponse {
        inputs = List.copyOf(inputs);
        warnings = List.copyOf(warnings);
        issues = List.copyOf(issues);
    }
}
