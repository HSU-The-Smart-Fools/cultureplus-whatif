package com.whatif.simulation.worker;

import com.whatif.aiclient.dto.AiDtos.JobRequest;
import com.whatif.aiclient.dto.AiDtos.JobResult;
import com.whatif.common.error.ApiErrorCode;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * worker가 쓰는 JSON 변환. 앱 전역 JsonMapper(@RequestBody 입력 규칙)와 분리된 전용 mapper다.
 *
 * <ul>
 *   <li>simulation.ai_request_jsonb ↔ B1 I03 {@link JobRequest}: 계약 examples/14 형식(snake_case, days_of_week는 MON~SUN,
 *       시각은 HH:mm).
 *       P06이 저장한 요청을 그대로 다시 보내므로(같은 simulation_id·같은 payload) 변환은 손실이 없어야 한다.</li>
 *   <li>error_jsonb: 계약 ApiError.error 형식 {code, message, field, details, request_id}.
 *       message는 내부 예외 문구를 공개하지 않도록 코드 이름을 쓴다(examples/21과 같은 방식).</li>
 * </ul>
 */
public final class AiJson {

    private static final String[] DAY_CODES = {"MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"};
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final JsonMapper mapper;

    public AiJson() {
        SimpleModule days = new SimpleModule("whatif-day-of-week");
        days.addSerializer(com.whatif.scenario.model.NormalizedScenario.class, new ValueSerializer<com.whatif.scenario.model.NormalizedScenario>() {
            @Override public void serialize(com.whatif.scenario.model.NormalizedScenario value,JsonGenerator gen,SerializationContext ctxt){ctxt.writeValue(gen,value.toJsonTree());}
        });
        days.addSerializer(DayOfWeek.class, new ValueSerializer<DayOfWeek>() {
            @Override
            public void serialize(DayOfWeek value, JsonGenerator gen, SerializationContext ctxt) {
                gen.writeString(DAY_CODES[value.getValue() - 1]);
            }
        });
        days.addDeserializer(DayOfWeek.class, new ValueDeserializer<DayOfWeek>() {
            @Override
            public DayOfWeek deserialize(JsonParser p, DeserializationContext ctxt) {
                String code = p.getValueAsString();
                for (int i = 0; i < DAY_CODES.length; i++) {
                    if (DAY_CODES[i].equals(code)) {
                        return DayOfWeek.of(i + 1);
                    }
                }
                return (DayOfWeek) ctxt.handleWeirdStringValue(DayOfWeek.class, code, "expected MON..SUN");
            }
        });
        // 운영 시각은 계약 형식 HH:mm (Jackson 기본은 HH:mm:ss). 같은 payload 재전송 시 AI 쪽 요청 해시가 달라지지 않게 한다.
        days.addSerializer(LocalTime.class, new ValueSerializer<LocalTime>() {
            @Override
            public void serialize(LocalTime value, JsonGenerator gen, SerializationContext ctxt) {
                if (value.getSecond() != 0 || value.getNano() != 0) {
                    throw new IllegalArgumentException("operating time must be HH:mm: " + value);
                }
                gen.writeString(value.format(HH_MM));
            }
        });
        this.mapper = JsonMapper.builder()
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .addModule(days)
                .build();
    }

    /** 저장된 ai_request_jsonb → I03 요청. 형식이 맞지 않으면 IllegalArgumentException. */
    public JobRequest readJobRequest(String json) {
        try {
            return mapper.readValue(json, JobRequest.class);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("ai_request_jsonb is not a valid I03 JobRequest", e);
        }
    }

    /** I03 요청 → ai_request_jsonb 텍스트(P06 저장·테스트용). */
    public String writeJobRequest(JobRequest request) {
        return mapper.writeValueAsString(request);
    }

    /** I05 응답 원본 → ai_result_jsonb 텍스트(AIJobResult 형식). */
    public String writeJobResult(JobResult result) {
        return mapper.writeValueAsString(result);
    }

    /** ai_result_jsonb·계약 예시 → I05 JobResult. */
    public JobResult readJobResult(String json) {
        return mapper.readValue(json, JobResult.class);
    }

    /** fallback_model_versions_jsonb 같은 문자열 배열. */
    public List<String> readStringList(String json) {
        return List.of(mapper.readValue(json, String[].class));
    }

    /** error_jsonb 객체. request_id는 최초 P06 요청 ID(C3). */
    public String errorJson(ApiErrorCode code, String requestId) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code.name());
        error.put("message", code.name());
        error.put("field", null);
        error.put("details", Map.of());
        error.put("request_id", requestId);
        return mapper.writeValueAsString(error);
    }

    /** error_jsonb의 code. 없거나 null이면 null. */
    public String errorCode(String errorJson) {
        if (errorJson == null) {
            return null;
        }
        JsonNode code = mapper.readTree(errorJson).get("code");
        return code == null || code.isNull() ? null : code.asString();
    }

    /** AI 오류 객체(I04 error)의 code를 공개 오류 코드로. 계약 코드가 아니면 null. */
    static ApiErrorCode publicCode(Object aiCode) {
        if (!(aiCode instanceof String s) || s.isBlank()) {
            return null;
        }
        try {
            return ApiErrorCode.valueOf(s);   // 대소문자 보정 없이 계약 코드와 정확히 같을 때만
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
