package com.whatif.scenario.api;

import com.whatif.scenario.model.ScenarioInput;

/**
 * [인터페이스 2/5] Public 입력 정규화 + 형식/업무 검증 (CONTRACT.md 1장). 상태 없음, DB·AI 호출 없음.
 * 시설 존재/지원 여부는 여기서 보지 않는다(B2가 FacilityCatalogGateway로 확인).
 * Plan·confirmed_attributes 소유 확인도 B2 몫이다(Plan 상태가 필요하므로).
 */
public interface ScenarioValidator {
    ValidationOutcome validate(ScenarioInput input);
    default ScenarioInputPolicy inputPolicy() { return ScenarioInputPolicy.standard(); }
}
