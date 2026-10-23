package com.whatif.app.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * 컨테이너 healthcheck용 Actuator: 관리 포트 분리, liveness·readiness 그룹, 상세 미노출, 공개 API 포트에는 없음.
 * DB 장애 시 readiness DOWN·복구 시 UP은 실제 컨테이너로 확인한다(deploy/backend2/compose-e2e.ps1).
 */
@Tag("app-it")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"whatif.data-mode=MOCK", "whatif.worker.enabled=false", "management.server.port=0"})
class HealthEndpointHttpIT {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("WHATIF_IT_DB_URL"));
        registry.add("spring.datasource.username", () -> System.getenv("WHATIF_IT_DB_USER"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("WHATIF_IT_DB_PASSWORD", ""));
    }

    @LocalServerPort
    int port;
    @LocalManagementPort
    int managementPort;

    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> get(int p, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + p + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @DisplayName("관리 포트의 liveness·readiness → 200 {\"status\":\"UP\"}만, 루트 health는 status + 그룹 이름만(구성요소·DB URL·상세 없음)")
    void probesUpWithoutDetails() throws Exception {
        assertNotEquals(port, managementPort, "management runs on its own port");
        for (String path : new String[]{"/actuator/health/liveness", "/actuator/health/readiness"}) {
            HttpResponse<String> r = get(managementPort, path);
            assertEquals(200, r.statusCode(), path);
            assertEquals("{\"status\":\"UP\"}", r.body(), path);
        }
        // 루트는 Spring이 probe 그룹 이름도 함께 준다(상세·구성요소·DB 정보는 없음).
        HttpResponse<String> root = get(managementPort, "/actuator/health");
        assertEquals(200, root.statusCode());
        assertEquals("{\"groups\":[\"liveness\",\"readiness\"],\"status\":\"UP\"}", root.body());
        assertFalse(root.body().contains("jdbc") || root.body().contains("components") || root.body().contains("postgres"));
    }

    @Test
    @DisplayName("공개 API 포트에는 actuator가 없다(404), health 외 actuator 엔드포인트도 열리지 않는다")
    void notOnPublicPort() throws Exception {
        assertEquals(404, get(port, "/actuator/health").statusCode());
        assertEquals(404, get(managementPort, "/actuator/env").statusCode());
        assertEquals(404, get(managementPort, "/actuator/beans").statusCode());
    }
}
