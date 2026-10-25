package com.whatif.simulation.validation;

import com.whatif.aiclient.dto.AiDtos.ValidateResponse;
import com.whatif.common.Issue;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.scenario.model.ScenarioInput;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * P05 POST /api/v1/simulations/validate (CONTRACT 1장 업무 오류·P05 판정 항목). Plan·Simulation을 만들거나 바꾸지 않고, I03~I05를 부르지 않는다.
 * 결과는 저장하지 않는다(P06이 I02를 다시 호출한다).
 *
 * <ul>
 *   <li>400·404·409·422: {@link ScenarioPreparer}가 ApiException으로 끝낸다.</li>
 *   <li>로컬 업무 오류 또는 B1 미지원 시설: AI를 부르지 않고 200 valid=false, predictable=false, snapshot·model=null,
 *       inputs=[]. 미지원 시설은 issues에 UNSUPPORTED_FACILITY(field facility_id)를 더한다.</li>
 *   <li>그 외: I02 → facility_supported = B1 지원 AND AI 지원, predictable·snapshot·model·inputs = AI 값,
 *       warnings = 로컬 경고 + AI 경고, issues = AI issues. valid = issues 없음 AND facility_supported AND predictable.</li>
 * </ul>
 */
public final class ScenarioValidationService {

    private final ScenarioPreparer preparer;
    private final AiPrecheck precheck;
    private final ForecastOriginPolicy policy;

    public ScenarioValidationService(ScenarioPreparer preparer, AiPrecheck precheck, ForecastOriginPolicy policy) {
        this.preparer = Objects.requireNonNull(preparer, "preparer");
        this.precheck = Objects.requireNonNull(precheck, "precheck");
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    public ValidationResponse validate(ScenarioInput input, String requestId) {
        PreparedScenario prepared = preparer.prepare(input);

        List<Issue> localIssues = new ArrayList<>(prepared.businessIssues());
        if (!prepared.facility().supported()) {
            localIssues.add(Issue.of(ApiErrorCode.UNSUPPORTED_FACILITY.name(), ApiErrorCode.UNSUPPORTED_FACILITY.name(),
                    "facility_id"));
        }
        if (!localIssues.isEmpty()) {
            // CONTRACT 1장 P05 판정 항목: 로컬 업무 오류가 있으면 AI를 호출하지 않는다.
            return new ValidationResponse(false, prepared.facility().supported(), false, policy.dataMode(), null, null,
                    List.of(), prepared.warnings(), localIssues);
        }

        ValidateResponse ai = precheck.validate(prepared, policy.forecastOrigin(), policy.dataMode(), requestId);
        boolean facilitySupported = prepared.facility().supported() && ai.facilitySupported();
        List<Issue> warnings = new ArrayList<>(prepared.warnings());
        warnings.addAll(ai.warnings());
        boolean valid = ai.issues().isEmpty() && facilitySupported && ai.predictable();
        return new ValidationResponse(valid, facilitySupported, ai.predictable(), ai.dataMode(), ai.dataSnapshotId(),
                ai.modelVersion(), ai.inputs(), warnings, ai.issues());
    }
}
