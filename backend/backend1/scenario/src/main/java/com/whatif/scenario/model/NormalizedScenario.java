package com.whatif.scenario.model;

import com.whatif.common.IndoorOutdoor;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 정규화된 Scenario (openapi NormalizedScenario). AI 내부 요청과 결과 plan.scenario에 그대로 쓴다.
 * plan_id/plan_version은 포함하지 않는다. fee/indoorOutdoor/targetAudience는 입력에서 생략됐으면 null(생략 유지).
 */
public record NormalizedScenario(
        String programName,
        EventType eventType,
        String description,
        String facilityId,
        LocalDate startDate,
        LocalDate endDate,
        Schedule operatingSchedule,
        Fee fee,
        IndoorOutdoor indoorOutdoor,
        TargetAudience targetAudience,
        List<String> confirmedAttributes,
        AiOptions aiOptions) {
    public NormalizedScenario(String programName,EventType eventType,String description,String facilityId,LocalDate startDate,LocalDate endDate,
                              Schedule operatingSchedule,Fee fee,IndoorOutdoor indoorOutdoor,TargetAudience targetAudience,List<String> confirmedAttributes){
        this(programName,eventType,description,facilityId,startDate,endDate,operatingSchedule,fee,indoorOutdoor,targetAudience,confirmedAttributes,null);
    }

    public enum EventType { EXHIBITION, EXPERIENCE, EDUCATION, PERFORMANCE }
    public enum FeeType { FREE, PAID, PARTIAL, UNDECIDED }
    public enum FeeBasis { PER_PERSON, PER_SESSION, PACKAGE, UNKNOWN }

    /** closedDates는 항상 존재(빈 배열 가능), 오름차순, 기간 안·운영 요일인 날짜만. */
    public record Schedule(List<DayOfWeek> daysOfWeek, LocalTime startTime, LocalTime endTime, List<LocalDate> closedDates) { }

    public record Fee(FeeType feeType, Long adultFeeKrw, Long childFeeKrw, FeeBasis feeBasis) { }

    /** ageGroups는 계약 코드 문자열(UNDER_10, 10S … 70_PLUS), 옵션 순서로 정렬됨. gender는 null 가능. */
    public record TargetAudience(List<String> ageGroups, String gender) { }

    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");
    private static final String[] DOW = {"MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"};

    /** snake_case JSON 트리(해시·로그·테스트용). 생략된 선택 객체는 키 자체를 넣지 않는다. */
    public Map<String, Object> toJsonTree() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("program_name", programName);
        m.put("event_type", eventType.name());
        m.put("description", description);
        m.put("facility_id", facilityId);
        m.put("start_date", startDate.toString());
        m.put("end_date", endDate.toString());
        Map<String, Object> s = new LinkedHashMap<>();
        List<String> days = new ArrayList<>();
        for (DayOfWeek d : operatingSchedule.daysOfWeek()) days.add(DOW[d.getValue() - 1]);
        s.put("days_of_week", days);
        s.put("start_time", operatingSchedule.startTime()==null?null:operatingSchedule.startTime().format(HM));
        s.put("end_time", operatingSchedule.endTime()==null?null:operatingSchedule.endTime().format(HM));
        List<String> closed = new ArrayList<>();
        for (LocalDate d : operatingSchedule.closedDates()) closed.add(d.toString());
        s.put("closed_dates", closed);
        m.put("operating_schedule", s);
        if (fee != null) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("fee_type", fee.feeType().name());
            f.put("adult_fee_krw", fee.adultFeeKrw());
            f.put("child_fee_krw", fee.childFeeKrw());
            f.put("fee_basis", fee.feeBasis().name());
            m.put("fee", f);
        }
        m.put("indoor_outdoor", indoorOutdoor == null ? null : indoorOutdoor.name());
        if (targetAudience != null) {
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("age_groups", new ArrayList<>(targetAudience.ageGroups()));
            t.put("gender", targetAudience.gender());
            m.put("target_audience", t);
        }
        m.put("confirmed_attributes", new ArrayList<>(confirmedAttributes));
        if(aiOptions!=null){
            Map<String,Object> options=new LinkedHashMap<>();options.put("interview",Boolean.TRUE.equals(aiOptions.interview()));
            if(aiOptions.nPersonas()!=null)options.put("n_personas",aiOptions.nPersonas());
            if(aiOptions.goalVisitors()!=null)options.put("goal_visitors",aiOptions.goalVisitors());
            if(aiOptions.venue()!=null)options.put("venue",aiOptions.venue());
            if(aiOptions.genre()!=null)options.put("genre",aiOptions.genre());
            m.put("ai_options",options);
        }
        return m;
    }
}
