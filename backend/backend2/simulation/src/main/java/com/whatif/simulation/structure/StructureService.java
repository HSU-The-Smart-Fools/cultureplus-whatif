package com.whatif.simulation.structure;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.dto.AiDtos.Attribute;
import com.whatif.aiclient.dto.AiDtos.AttributeCandidates;
import com.whatif.aiclient.dto.AiDtos.StructureRequest;
import com.whatif.common.DataMode;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.error.ApiException;
import com.whatif.scenario.model.NormalizedScenario.EventType;
import com.whatif.simulation.domain.plan.Plan;
import com.whatif.simulation.domain.plan.PlanState;
import com.whatif.simulation.persistence.PlanRepository;
import com.whatif.simulation.persistence.PlanRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * P04 POST /api/v1/plans/structure (CONTRACT 2장, openapi StructureRequest·StructureResponse, examples/04·05).
 *
 * <ol>
 *   <li>형식 검증·정규화: 세 필드 필수, 양끝 공백 제거·CRLF→LF(CONTRACT 1장 문자열 정규화 항목, B1 ScenarioValidator와 같은 규칙),
 *       program_name 1~100자, description 1~5000자, event_type enum. 위반 → 400 VALIDATION_ERROR</li>
 *   <li>I01(B1 InternalAiClient.structure)을 정규화한 요청과 request_id로 호출. 트랜잭션 없음. 오류 → 502/504(B1 code)</li>
 *   <li>후보 검증(openapi AIAttributeCandidates·Attribute, CONTRACT 2장 속성 해소·evidence_text 항목). 위반 → 502 AI_RESPONSE_INVALID, 아무것도 저장 안 함</li>
 *   <li>서버가 plan_id 발급 → DRAFT Plan INSERT(version 1, 원문·후보·사전 버전, scenario·sealed_at NULL). 실패 → 500</li>
 * </ol>
 * 후보는 그대로 저장·반환한다(자동 확정·정보 추가 없음). 빈 후보 배열은 계약상 허용되는 정상 응답이다(minItems 없음).
 */
public final class StructureService {

    private static final Logger log = LoggerFactory.getLogger(StructureService.class);
    private static final Set<String> ATTRIBUTE_TYPES = Set.of("GENRE", "FORMAT", "BRAND", "PERSON", "IP");
    private static final Set<String> SOURCE_FIELDS = Set.of("program_name", "description");
    private static final int MAX_ATTRIBUTES = 20;

    private final InternalAiClient ai;
    private final PlanRepository plans;
    private final DataMode dataMode;
    private final Clock clock;
    private final JsonMapper json = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .build();

    public StructureService(InternalAiClient ai, PlanRepository plans, DataMode dataMode, Clock clock) {
        this.ai = Objects.requireNonNull(ai, "ai");
        this.plans = Objects.requireNonNull(plans, "plans");
        this.dataMode = Objects.requireNonNull(dataMode, "dataMode");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public StructureResponse structure(StructureRequest input, String requestId) {
        boolean synchronous = ai instanceof com.whatif.aiclient.api.SynchronousAiClient;
        StructureRequest normalized = normalize(input,
                synchronous && ((com.whatif.aiclient.api.SynchronousAiClient)ai).optionalDailyInput(), synchronous ? 1000 : 5000);

        AttributeCandidates candidates;
        try {
            candidates = ai.structure(normalized, requestId);
        } catch (AiClientException e) {
            ApiErrorCode code = e.code() != null ? e.code() : ApiErrorCode.AI_UNAVAILABLE;
            throw new ApiException(code, code.name(), null, Map.of());
        }
        List<String> violations = violations(candidates, normalized);
        if (!violations.isEmpty()) {
            log.warn("I01 response rejected: {}", violations);
            throw new ApiException(ApiErrorCode.AI_RESPONSE_INVALID, ApiErrorCode.AI_RESPONSE_INVALID.name(), null, Map.of());
        }

        String planId = "PLN_" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        plans.insert(new PlanRow(planId, Plan.VERSION, PlanState.DRAFT, json.writeValueAsString(normalized),
                json.writeValueAsString(candidates.attributes()), candidates.dictionaryVersion(), null, now, null));
        return new StructureResponse(candidates.dictionaryVersion(), candidates.attributes(), dataMode.name(), planId,
                Plan.VERSION);
    }

    /** CONTRACT 1장 문자열 정규화 항목: 양끝 공백 제거·CRLF→LF 후 길이·enum 검사. B1 BasicScenarioValidator와 같은 규칙이어야 P05·P06 원문 비교가 맞는다. */
    static StructureRequest normalize(StructureRequest input) {return normalize(input,false);}
    static StructureRequest normalize(StructureRequest input,boolean optionalDailyInput) {
        return normalize(input,optionalDailyInput,optionalDailyInput?1000:5000);
    }
    static StructureRequest normalize(StructureRequest input,boolean optionalDailyInput,int maxDescriptionLength) {
        String name = input == null ? null : clean(input.programName());
        String type = input == null ? null : input.eventType();
        String description = input == null ? null : clean(input.description());
        List<Map<String, Object>> errors = new ArrayList<>();
        if(optionalDailyInput && description==null)description="";
        if(!optionalDailyInput || !description.isEmpty())length(errors, "description", description, maxDescriptionLength);
        if (type == null) {
            errors.add(error("event_type", "필수"));
        } else {
            try {
                EventType.valueOf(type);
            } catch (IllegalArgumentException e) {
                errors.add(error("event_type", "허용되지 않은 값: " + type));
            }
        }
        length(errors, "program_name", name, 100);
        // B1 ApiExceptionHandler와 같은 모양: field 순 정렬, 최상위 field = 첫 오류
        errors.sort(java.util.Comparator.comparing(m -> (String) m.get("field")));
        if (!errors.isEmpty()) {
            throw new ApiException(ApiErrorCode.VALIDATION_ERROR, ApiErrorCode.VALIDATION_ERROR.name(),
                    (String) errors.get(0).get("field"), Map.of("errors", errors));
        }
        return new StructureRequest(name, type, description);
    }

    static String clean(String s) {
        return s == null ? null : s.strip().replace("\r\n", "\n");
    }

    private static void length(List<Map<String, Object>> errors, String field, String value, int max) {
        if (value == null) {
            errors.add(error(field, "필수"));
        } else if (value.isEmpty() || value.length() > max) {
            errors.add(error(field, "1~" + max + "자"));
        }
    }

    private static Map<String, Object> error(String field, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("field", field);
        m.put("message", message);
        return m;
    }

    /** I01 응답 검증. 하나라도 어긋나면 응답 전체를 거절한다(고쳐 쓰지 않는다). */
    private List<String> violations(AttributeCandidates c, StructureRequest source) {
        List<String> v = new ArrayList<>();
        if (c == null) {
            return List.of("empty response");
        }
        if (c.dataMode() != dataMode) {
            v.add("data_mode " + c.dataMode() + " != " + dataMode);
        }
        if (c.dictionaryVersion() == null || c.dictionaryVersion().isBlank() || c.dictionaryVersion().length() > 100) {
            v.add("dictionary_version must be 1..100 chars");
        }
        if (c.attributes() == null) {
            v.add("attributes missing");
            return v;
        }
        if (c.attributes().size() > MAX_ATTRIBUTES) {
            v.add("more than " + MAX_ATTRIBUTES + " attributes");
        }
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < c.attributes().size(); i++) {
            Attribute a = c.attributes().get(i);
            String at = "attributes[" + i + "]";
            if (a == null) {
                v.add(at + " null");
                continue;
            }
            if (!lengthOk(a.attrId(), 100)) v.add(at + ".attr_id");
            else if (!ids.add(a.attrId())) v.add(at + ".attr_id duplicated: " + a.attrId());
            if (!ATTRIBUTE_TYPES.contains(a.type())) v.add(at + ".type");
            if (!lengthOk(a.value(), 500)) v.add(at + ".value");
            if (!lengthOk(a.evidenceText(), 500)) v.add(at + ".evidence_text");
            if (!"SUGGESTED".equals(a.status())) v.add(at + ".status must be SUGGESTED");
            if (!SOURCE_FIELDS.contains(a.sourceField())) {
                v.add(at + ".source_field");
            } else if (a.evidenceText() != null) {
                String text = "program_name".equals(a.sourceField()) ? source.programName() : source.description();
                if (!text.contains(a.evidenceText())) {
                    v.add(at + ".evidence_text not found in " + a.sourceField());
                }
            }
        }
        return v;
    }

    private static boolean lengthOk(String s, int max) {
        return s != null && !s.isEmpty() && s.length() <= max;
    }
}
