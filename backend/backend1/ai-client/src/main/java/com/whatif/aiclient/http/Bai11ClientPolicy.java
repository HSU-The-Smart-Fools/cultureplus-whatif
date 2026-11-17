package com.whatif.aiclient.http;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.aiclient.model.OfficialFacilityMapping;
import com.whatif.common.DataMode;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.scenario.model.NormalizedScenario;

import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Local BAI capability checks. Does not claim a reserved facility has an approved model bundle. */
final class Bai11ClientPolicy {
    private Bai11ClientPolicy() { }
    static void job(AiDtos.JobRequest request) {
        NormalizedScenario sc = request.simulationRequest();
        if (sc == null || !OfficialFacilityMapping.KEYS.containsKey(sc.facilityId()))
            throw new AiClientException(ApiErrorCode.UNSUPPORTED_FACILITY, null, false, "Unmapped official facility", null);
        long length = sc.startDate() == null || sc.endDate() == null ? 0 : ChronoUnit.DAYS.between(sc.startDate(), sc.endDate()) + 1;
        if (request.dataMode() != DataMode.REAL || sc.eventType() != NormalizedScenario.EventType.EXHIBITION
                || length < 7 || length > 182 || request.forecastOrigin() == null
                || !sc.startDate().isAfter(request.forecastOrigin()) || sc.endDate().getYear() > 2028
                || sc.confirmedAttributes() == null || !sc.confirmedAttributes().isEmpty()
                || request.confirmedAttributes() == null || !request.confirmedAttributes().isEmpty())
            throw new AiClientException(ApiErrorCode.OUT_OF_SUPPORTED_RANGE, null, false, "Outside BAI-1.1 capability", null);
    }
    static void accepted(AiDtos.JobRequest request, AiDtos.JobAccepted accepted) {
        if (!Objects.equals(request.simulationId(), accepted.simulationId())
                || !Objects.equals(request.dataSnapshotId(), accepted.dataSnapshotId())
                || !Objects.equals(request.modelVersion(), accepted.modelVersion()) || request.dataMode() != accepted.dataMode())
            throw AiErrorMapper.invalid(AiOperation.I03, "acceptance does not match pinned request", null);
    }
    static void precheck(AiDtos.ValidateRequest request, AiDtos.ValidateResponse result) {
        if (result.dataMode() != request.dataMode())
            throw AiErrorMapper.invalid(AiOperation.I02, "data mode mismatch", null);
        if (!result.predictable() || result.dataMode() != DataMode.REAL) return;
        if (!result.facilitySupported()) throw AiErrorMapper.invalid(AiOperation.I02, "unsupported facility marked predictable", null);
        Map<String, AiDtos.InputApplication> fields = new HashMap<>();
        for (var input : result.inputs())
            if (fields.put(input.field(), input) != null) throw AiErrorMapper.invalid(AiOperation.I02, "duplicate input disclosure", null);
        var schedule = fields.get("operating_schedule");
        if (schedule == null || !"PARTIALLY_APPLIED".equals(schedule.status()) || !"DAILY_GRAIN_ONLY".equals(schedule.reasonCode()))
            throw AiErrorMapper.invalid(AiOperation.I02, "operating hours nonapplication is not disclosed", null);
        for (String field : java.util.List.of("program_name", "description")) {
            var input = fields.get(field);
            if (input == null || !"STORED".equals(input.status()) || input.reasonCode() == null || input.reasonCode().isBlank())
                throw AiErrorMapper.invalid(AiOperation.I02, "text nonapplication is not disclosed", null);
        }
        var scenario = request.simulationRequest();
        if (scenario != null) {
            if (scenario.fee() != null) stored(fields, "fee");
            if (scenario.targetAudience() != null) stored(fields, "target_audience");
            if (scenario.indoorOutdoor() != null) stored(fields, "indoor_outdoor");
        }
    }
    private static void stored(Map<String, AiDtos.InputApplication> fields, String field) {
        var input = fields.get(field);
        if (input == null || !"STORED".equals(input.status()) || input.reasonCode() == null || input.reasonCode().isBlank())
            throw AiErrorMapper.invalid(AiOperation.I02, "unused input is not disclosed", null);
    }
}
