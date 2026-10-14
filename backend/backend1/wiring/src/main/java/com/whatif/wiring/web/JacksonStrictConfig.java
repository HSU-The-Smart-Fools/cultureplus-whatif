package com.whatif.wiring.web;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;

/**
 * 앱 전역 JsonMapper에 B1 입력 규칙을 건다. B2 코드 변경 없이 @RequestBody에 자동 적용된다(B2 DTO 포함).
 * - 모르는 키 400 (CONTRACT 1장, openapi additionalProperties:false). Spring Boot 기본값은 무시이므로 다시 켠다.
 * - 스칼라 타입 강제 변환 금지 (openapi type, CONTRACT 1장 "타입은 400"): "5000"→숫자, "true"→불리언, 숫자·불리언→문자열,
 *   5000.5→정수, ""→숫자/불리언을 모두 거절한다.
 * - ScenarioInputJacksonModule: ScenarioInput snake_case 매핑 + 명시적 null 400.
 * Boot 기본 customizer(spring.jackson.* 적용) 뒤에 실행되도록 순서를 지정하지 않는다(기본 = 가장 늦게).
 * 실패는 HttpMessageNotReadableException → ApiExceptionHandler → 400 VALIDATION_ERROR(field = JSON 경로).
 */
@Configuration(proxyBeanMethods = false)
public class JacksonStrictConfig {

    @Bean
    JsonMapperBuilderCustomizer whatifStrictInput() {
        return builder -> {
            builder.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                    .addModule(new ScenarioInputJacksonModule());
            rejectScalarCoercion(builder);
        };
    }

    private static void rejectScalarCoercion(JsonMapper.Builder builder) {
        for (LogicalType target : new LogicalType[]{LogicalType.Integer, LogicalType.Float, LogicalType.Boolean}) {
            builder.withCoercionConfig(target, c -> c
                    .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail));
        }
        builder.withCoercionConfig(LogicalType.Integer, c -> c.setCoercion(CoercionInputShape.Float, CoercionAction.Fail));
        builder.withCoercionConfig(LogicalType.Boolean, c -> c.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail));
        builder.withCoercionConfig(LogicalType.Textual, c -> c
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
    }
}
