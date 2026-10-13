package com.whatif.aiclient.api;

import com.whatif.common.DataMode;
import com.whatif.scenario.model.NormalizedScenario;

import java.time.LocalDate;
import java.util.List;

/** B2가 접수 때 저장한 값. AI 결과가 이 값과 맞는지 AiResultValidator가 대조한다. */
public record ExpectedRun(
        String simulationId,
        String aiJobId,
        LocalDate forecastOrigin,
        DataMode dataMode,
        String modelVersion,
        String dataSnapshotId,
        List<String> fallbackModelVersions,
        NormalizedScenario scenario) {
}
