package com.whatif.scenario.model;

import java.util.List;

/**
 * Public P05/P06 요청 body (openapi ScenarioInput). 값 형식 검증을 검증기에서 하려고 날짜·Enum도 String으로 받는다.
 * 순수 Java다(Jackson 어노테이션 없음). JSON 매핑(snake_case)·명시적 null·모르는 키 규칙은
 * wiring의 ScenarioInputJacksonModule이 @RequestBody ScenarioInput에 자동 적용한다(B2 코드 변경 없음).
 * 이 record의 null은 "생략"이다. 날짜 범위 제한(2025 등)은 두지 않는다(start_date/end_date는 기획 프로그램의 미래 날짜).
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
        Integer planVersion,
        AiOptions aiOptions) {
    public ScenarioInput(String programName,String eventType,String description,String facilityId,String startDate,String endDate,
                         Schedule operatingSchedule,FeeInput fee,String indoorOutdoor,TargetAudienceInput targetAudience,
                         List<String> confirmedAttributes,String planId,Integer planVersion){
        this(programName,eventType,description,facilityId,startDate,endDate,operatingSchedule,fee,indoorOutdoor,targetAudience,confirmedAttributes,planId,planVersion,null);
    }

    /**
     * 생략은 허용하지만 키가 있으면 null일 수 없는 JSON 경로(openapi: required 아님 + nullable 아님).
     * CONTRACT 1장의 fee:null·target_audience:null 400을 포함한다. indoor_outdoor·금액·gender는 nullable이라 없다.
     * openapi와 같은지는 scenario 테스트(NonNullIfPresentContractTest)가 확인한다.
     */
    public static final List<String> NON_NULL_IF_PRESENT = List.of(
            "fee", "target_audience", "confirmed_attributes", "plan_id", "plan_version",
            "operating_schedule.closed_dates", "fee.fee_basis");

    public record Schedule(List<String> daysOfWeek, String startTime, String endTime, List<String> closedDates) { }

    public record FeeInput(String feeType, Long adultFeeKrw, Long childFeeKrw, String feeBasis) { }

    public record TargetAudienceInput(List<String> ageGroups, String gender) { }
}
