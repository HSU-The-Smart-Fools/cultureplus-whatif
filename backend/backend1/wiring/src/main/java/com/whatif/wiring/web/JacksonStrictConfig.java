package com.whatif.wiring.web;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.DeserializationFeature;

/**
 * 앱 전역 JsonMapper에 B1 입력 규칙을 건다. B2 코드 변경 없이 @RequestBody에 자동 적용된다.
 * - 모르는 키 400 (CONTRACT 1장, openapi additionalProperties:false). Spring Boot 기본값은 무시이므로 다시 켠다. B2 요청에도 적용된다.
 * - ScenarioInputJacksonModule: ScenarioInput snake_case 매핑 + 명시적 null 400.
 * Boot 기본 customizer(spring.jackson.* 적용) 뒤에 실행되도록 순서를 지정하지 않는다(기본 = 가장 늦게).
 * 실패는 HttpMessageNotReadableException → ApiExceptionHandler → 400 VALIDATION_ERROR(field = JSON 경로).
 */
@Configuration(proxyBeanMethods = false)
public class JacksonStrictConfig {

    @Bean
    JsonMapperBuilderCustomizer whatifStrictInput() {
        return builder -> builder
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .addModule(new ScenarioInputJacksonModule());
    }
}
