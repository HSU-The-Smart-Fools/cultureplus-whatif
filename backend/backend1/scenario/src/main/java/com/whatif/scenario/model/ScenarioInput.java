package com.whatif.scenario.model;

import java.util.List;

/**
 * Public P05/P06 요청 body (openapi ScenarioInput). 값 형식 검증을 검증기에서 하려고 날짜·Enum도 String으로 받는다.
 * JSON 매핑은 전역 SNAKE_CASE 설정을 쓴다(program_name ↔ programName).
 * 주의: fee:null / target_audience:null(명시적 null)은 400이어야 하므로 컨트롤러 역직렬화 단계에서 "필드 생략"과 구분해 거절한다(TODO B1).
 */
public record ScenarioInput(
        String programName,
        String eventType,
        String description,
        String facilityId,
        String startDate,
        String endDate,
        Schedule operatingSchedule,
        FeeInput fee,
        String indoorOutdoor,
        TargetAudienceInput targetAudience,
        List<String> confirmedAttributes,
        String planId,
        Integer planVersion) {

    public record Schedule(List<String> daysOfWeek, String startTime, String endTime, List<String> closedDates) { }

    public record FeeInput(String feeType, Long adultFeeKrw, Long childFeeKrw, String feeBasis) { }

    public record TargetAudienceInput(List<String> ageGroups, String gender) { }
}
