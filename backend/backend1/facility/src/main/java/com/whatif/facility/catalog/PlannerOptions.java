package com.whatif.facility.catalog;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.List;

/** openapi PlannerOptions (P01). 값은 계약 examples/01과 같다. 순서도 계약 순서(age_groups 정렬 기준이기도 하다). */
@JsonInclude(JsonInclude.Include.ALWAYS)
@JsonPropertyOrder({"options_version", "event_types", "fee_types", "indoor_outdoor", "age_groups",
        "days_of_week", "genders", "fee_bases", "facility_types"})
public record PlannerOptions(
        @JsonProperty("options_version") String optionsVersion,
        @JsonProperty("event_types") List<Option> eventTypes,
        @JsonProperty("fee_types") List<Option> feeTypes,
        @JsonProperty("indoor_outdoor") List<Option> indoorOutdoor,
        @JsonProperty("age_groups") List<Option> ageGroups,
        @JsonProperty("days_of_week") List<Option> daysOfWeek,
        @JsonProperty("genders") List<Option> genders,
        @JsonProperty("fee_bases") List<Option> feeBases,
        @JsonProperty("facility_types") List<Option> facilityTypes) {

    @JsonPropertyOrder({"code", "label"})
    public record Option(@JsonProperty("code") String code, @JsonProperty("label") String label) { }

    private static Option o(String code, String label) { return new Option(code, label); }

    public static final PlannerOptions V1_2 = new PlannerOptions(
            "options_1.2",
            List.of(o("EXHIBITION", "전시"), o("EXPERIENCE", "체험"), o("EDUCATION", "교육"), o("PERFORMANCE", "공연")),
            List.of(o("FREE", "무료"), o("PAID", "유료"), o("PARTIAL", "일부 유료"), o("UNDECIDED", "미정")),
            List.of(o("INDOOR", "실내"), o("OUTDOOR", "야외"), o("MIXED", "복합")),
            List.of(o("UNDER_10", "10세 미만"), o("10S", "10대"), o("20S", "20대"), o("30S", "30대"),
                    o("40S", "40대"), o("50S", "50대"), o("60S", "60대"), o("70_PLUS", "70세 이상")),
            List.of(o("MON", "월요일"), o("TUE", "화요일"), o("WED", "수요일"), o("THU", "목요일"),
                    o("FRI", "금요일"), o("SAT", "토요일"), o("SUN", "일요일")),
            List.of(o("F", "여성"), o("M", "남성"), o("ALL", "전체"), o("UNSPECIFIED", "지정하지 않음")),
            List.of(o("PER_PERSON", "1인 기준"), o("PER_SESSION", "회차 기준"), o("PACKAGE", "패키지"), o("UNKNOWN", "미확인")),
            List.of(o("ART_MUSEUM", "미술관"), o("MUSEUM", "박물관"), o("SCIENCE_MUSEUM", "과학관"),
                    o("EXHIBITION_HALL", "전시관"), o("OTHER", "기타")));
}
