package com.whatif.scenario.api;

import com.whatif.common.Issue;
import com.whatif.scenario.model.NormalizedScenario;

import java.time.LocalDate;
import java.util.List;

/**
 * 검증 결과. B2가 HTTP로 바꾸는 규칙:
 * - formatErrors 비어 있지 않음 → 400 VALIDATION_ERROR (normalized=null)
 * - businessIssues 비어 있지 않음 → P05: 200 valid=false + issues / P06: 422 INVALID_SCENARIO + details.issues (AI 호출 안 함)
 * - warnings는 응답 warnings[]에 그대로
 * operatingDays = 기간 ∩ 운영 요일 − closed_dates (검증된 시설 휴관 보정은 AI/Data 쪽).
 */
public record ValidationOutcome(
        NormalizedScenario normalized,
        List<Issue> formatErrors,
        List<Issue> businessIssues,
        List<Issue> warnings,
        List<LocalDate> operatingDays) {

    public boolean hasFormatErrors() { return !formatErrors.isEmpty(); }
    public boolean isBusinessValid() { return formatErrors.isEmpty() && businessIssues.isEmpty(); }
}
