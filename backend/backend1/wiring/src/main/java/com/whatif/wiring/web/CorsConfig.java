package com.whatif.wiring.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Arrays;

/**
 * CORS는 승인된 Frontend origin만 허용한다(CONTRACT 8장 저장 경계와 배포, CORS 항목).
 * whatif.cors.allowed-origins(환경변수 WHATIF_CORS_ALLOWED_ORIGINS, 쉼표 구분). 기본값 비어 있음 = 교차 출처 전부 거절(403).
 */
@Configuration(proxyBeanMethods = false)
public class CorsConfig implements WebMvcConfigurer {
    private final String[] allowedOrigins;

    public CorsConfig(@Value("${whatif.cors.allowed-origins:}") String allowedOrigins) {
        this.allowedOrigins = Arrays.stream(allowedOrigins.split(","))
                .map(String::strip).filter(s -> !s.isEmpty()).toArray(String[]::new);
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        // origin이 0개여도 매핑은 등록한다. 그래야 서버가 교차 출처 요청을 명시적으로 403으로 거절한다.
        registry.addMapping("/api/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "OPTIONS")
                .allowedHeaders("Content-Type", "Idempotency-Key", RequestIdFilter.HEADER)
                .exposedHeaders(RequestIdFilter.HEADER)
                .allowCredentials(false)
                .maxAge(3600);
    }
}
