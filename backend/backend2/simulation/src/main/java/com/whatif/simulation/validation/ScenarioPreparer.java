package com.whatif.simulation.validation;

import com.whatif.aiclient.dto.AiDtos.Attribute;
import com.whatif.common.Issue;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.error.ApiException;
import com.whatif.facility.api.FacilityCatalogGateway;
import com.whatif.facility.api.FacilitySnapshot;
import com.whatif.scenario.api.ScenarioValidator;
import com.whatif.scenario.api.ValidationOutcome;
import com.whatif.scenario.model.NormalizedScenario;
import com.whatif.scenario.model.ScenarioInput;
import com.whatif.simulation.domain.plan.PlanState;
import com.whatif.simulation.persistence.PlanRepository;
import com.whatif.simulation.persistence.PlanRow;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * P05·P06 공통 입력 처리 (CONTRACT 1·2장). DB는 읽기만 한다(Plan 조회). AI는 부르지 않는다.
 *
 * <ol>
 *   <li>B1 ScenarioValidator: 정규화 + 형식 검증. 형식 오류 → 400 VALIDATION_ERROR(plan_id·plan_version 짝 규칙 포함)</li>
 *   <li>B1 FacilityCatalogGateway: 없는 시설 → 404 FACILITY_NOT_FOUND</li>
 *   <li>plan_id가 있으면: 없음 → 404 PLAN_NOT_FOUND, 버전 다름 → 409 PLAN_VERSION_CONFLICT,
 *       DRAFT 원문 세 필드가 정규화 입력과 다름 → 409 PLAN_CONTENT_CONFLICT</li>
 *   <li>confirmed_attributes: Plan 없이 보냄·Plan 후보에 없는 ID → 422 UNCONFIRMED_ATTRIBUTES. 있으면 후보 객체로 해소</li>
 * </ol>
 * 업무 오류·경고는 예외로 바꾸지 않고 결과에 담는다(P05와 P06의 HTTP 처리가 다르다).
 */
public final class ScenarioPreparer {

    private final ScenarioValidator scenarioValidator;
    private final FacilityCatalogGateway facilities;
    private final PlanRepository plans;
    private final JsonMapper json = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .build();

    public ScenarioPreparer(ScenarioValidator scenarioValidator, FacilityCatalogGateway facilities, PlanRepository plans) {
        this.scenarioValidator = Objects.requireNonNull(scenarioValidator, "scenarioValidator");
        this.facilities = Objects.requireNonNull(facilities, "facilities");
        this.plans = Objects.requireNonNull(plans, "plans");
    }

    /** P05: 정규화·형식 검증 + 시설·Plan·속성 확인을 한 번에. */
    public PreparedScenario prepare(ScenarioInput input) {
        return resolve(input, normalize(input));
    }

    /**
     * 1단계: B1 정규화·형식 검증만(DB·시설 조회 없음). 형식 오류는 400.
     * P06은 이 결과로 Idempotency 해시를 계산하고 기존 key를 먼저 확인한 뒤 {@link #resolve}로 넘어간다.
     */
    public ValidationOutcome normalize(ScenarioInput input) {
        ValidationOutcome outcome = scenarioValidator.validate(input);
        if (outcome.hasFormatErrors()) {
            throw formatError(outcome.formatErrors());
        }
        return outcome;
    }

    /** 2단계: 시설(404)·Plan(404·409)·confirmed_attributes(422) 확인. outcome은 {@link #normalize}의 결과. */
    public PreparedScenario resolve(ScenarioInput input, ValidationOutcome outcome) {
        NormalizedScenario scenario = outcome.normalized();

        FacilitySnapshot facility = facilities.findById(scenario.facilityId())
                .orElseThrow(() -> new ApiException(ApiErrorCode.FACILITY_NOT_FOUND,
                        ApiErrorCode.FACILITY_NOT_FOUND.name(), "facility_id", Map.of()));

        Optional<PlanRow> plan = Optional.empty();
        if (input.planId() != null) {
            PlanRow row = plans.findById(input.planId())
                    .orElseThrow(() -> new ApiException(ApiErrorCode.PLAN_NOT_FOUND,
                            ApiErrorCode.PLAN_NOT_FOUND.name(), "plan_id", Map.of()));
            if (!Objects.equals(input.planVersion(), row.version())) {
                throw new ApiException(ApiErrorCode.PLAN_VERSION_CONFLICT, ApiErrorCode.PLAN_VERSION_CONFLICT.name(),
                        "plan_version", Map.of());
            }
            if (row.state() == PlanState.DRAFT && !sameStructureInput(row, scenario)) {
                throw new ApiException(ApiErrorCode.PLAN_CONTENT_CONFLICT, ApiErrorCode.PLAN_CONTENT_CONFLICT.name(),
                        null, Map.of());
            }
            plan = Optional.of(row);
        }

        List<Attribute> confirmed = resolveAttributes(scenario.confirmedAttributes(), plan);
        return new PreparedScenario(scenario, facility, plan, confirmed, outcome.businessIssues(), outcome.warnings(),
                outcome.operatingDays());
    }

    /** CONTRACT 2장: DRAFT의 program_name/event_type/description이 저장된 정규화 원문과 같아야 한다. */
    private boolean sameStructureInput(PlanRow plan, NormalizedScenario scenario) {
        JsonNode stored = json.readTree(plan.structureInputJson());
        return scenario.programName().equals(text(stored, "program_name"))
                && scenario.eventType().name().equals(text(stored, "event_type"))
                && scenario.description().equals(text(stored, "description"));
    }

    private static String text(JsonNode node, String key) {
        JsonNode v = node.get(key);
        return v == null || v.isNull() ? null : v.asString();
    }

    /** confirmed_attributes ID → Plan 후보 Attribute 객체. 후보 소유가 아니면 422 (CONTRACT 1장 Plan·속성 오류 항목, 2장 속성 해소 항목). */
    private List<Attribute> resolveAttributes(List<String> ids, Optional<PlanRow> plan) {
        if (ids.isEmpty()) {
            return List.of();
        }
        if (plan.isEmpty()) {
            throw unconfirmed();
        }
        Map<String, Attribute> candidates = new LinkedHashMap<>();
        for (Attribute a : json.readValue(plan.get().attributesJson(), Attribute[].class)) {
            candidates.put(a.attrId(), a);
        }
        List<Attribute> resolved = new ArrayList<>(ids.size());
        for (String id : ids) {
            Attribute a = candidates.get(id);
            if (a == null) {
                throw unconfirmed();
            }
            resolved.add(a);
        }
        return resolved;
    }

    private static ApiException unconfirmed() {
        return new ApiException(ApiErrorCode.UNCONFIRMED_ATTRIBUTES, ApiErrorCode.UNCONFIRMED_ATTRIBUTES.name(),
                "confirmed_attributes", Map.of());
    }

    /** B1 ApiExceptionHandler의 제약 위반 응답과 같은 모양: details.errors = [{field, message}], field = 첫 오류. */
    private static ApiException formatError(List<Issue> errors) {
        List<Issue> sorted = new ArrayList<>(errors);
        sorted.sort(Comparator.comparing(Issue::field, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Issue::message, Comparator.nullsLast(Comparator.naturalOrder())));
        List<Map<String, Object>> list = new ArrayList<>();
        for (Issue i : sorted) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("field", i.field());
            m.put("message", i.message() == null ? "invalid" : i.message());
            list.add(m);
        }
        return new ApiException(ApiErrorCode.VALIDATION_ERROR, ApiErrorCode.VALIDATION_ERROR.name(),
                sorted.get(0).field(), Map.of("errors", list));
    }
}
