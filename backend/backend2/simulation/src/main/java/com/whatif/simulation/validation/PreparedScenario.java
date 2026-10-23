package com.whatif.simulation.validation;

import com.whatif.aiclient.dto.AiDtos.Attribute;
import com.whatif.common.Issue;
import com.whatif.facility.api.FacilitySnapshot;
import com.whatif.scenario.model.NormalizedScenario;
import com.whatif.simulation.persistence.PlanRow;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * P05·P06 공통 사전 처리 결과. 400·404·409·422는 이미 예외로 끝났고, 여기까지 온 입력은 형식이 맞고
 * 시설·Plan·속성 소유관계가 확인된 상태다. 업무 오류(businessIssues)는 P05가 200 valid=false, P06이 422로 바꾼다.
 *
 * @param normalized         B1이 정규화한 Scenario
 * @param facility           시설 표시 정보 + B1 승인 지원 여부
 * @param plan               plan_id가 있었으면 그 Plan
 * @param confirmedAttributes confirmed_attributes ID를 Plan 후보에서 해소한 Attribute 객체(ID 오름차순)
 * @param businessIssues     로컬 업무 오류(B1 ScenarioValidator)
 * @param warnings           로컬 경고(B1 ScenarioValidator)
 * @param operatingDays      실제 운영일(B1)
 */
public record PreparedScenario(
        NormalizedScenario normalized,
        FacilitySnapshot facility,
        Optional<PlanRow> plan,
        List<Attribute> confirmedAttributes,
        List<Issue> businessIssues,
        List<Issue> warnings,
        List<LocalDate> operatingDays) {

    public PreparedScenario {
        confirmedAttributes = List.copyOf(confirmedAttributes);
        businessIssues = List.copyOf(businessIssues);
        warnings = List.copyOf(warnings);
        operatingDays = List.copyOf(operatingDays);
    }
}
