package com.whatif.aiclient.http;

import com.whatif.scenario.model.NormalizedScenario;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

/**
 * 내부 AI 요청·응답 전용 JsonMapper. 앱 전역 JsonMapper(Spring)를 쓰지 않는다:
 * 전역 설정이 바뀌어도 AI 계약 JSON이 바뀌지 않고, 응답 파싱 실패가 400 VALIDATION_ERROR로 새지 않는다.
 * - 키는 snake_case. NormalizedScenario는 toJsonTree()(해시·저장과 같은 모양)로 쓴다.
 * - 응답: 모르는 키·중복 키·JSON 뒤 군더더기 거절. 실제 판정은 OpenApiResponseValidator가 먼저 한다.
 */
final class AiJson {
    private AiJson() { }

    static final JsonMapper MAPPER = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .addModule(new SimpleModule("whatif-ai-json").addSerializer(NormalizedScenario.class, new ScenarioSerializer()))
            .build();

    static final class ScenarioSerializer extends ValueSerializer<NormalizedScenario> {
        @Override
        public void serialize(NormalizedScenario value, JsonGenerator gen, SerializationContext ctxt) {
            ctxt.writeValue(gen, value.toJsonTree());
        }
    }
}
