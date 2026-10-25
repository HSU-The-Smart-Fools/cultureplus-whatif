package com.whatif.wiring;

import com.whatif.aiclient.api.AiResultValidator;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.http.AiClientSettings;
import com.whatif.aiclient.http.HttpInternalAiClient;
import com.whatif.aiclient.stub.EnvelopeAiResultValidator;
import com.whatif.aiclient.stub.FixtureInternalAiClient;
import com.whatif.common.DataMode;
import com.whatif.common.hash.CanonicalHasher;
import com.whatif.common.hash.Sha256CanonicalHasher;
import com.whatif.facility.api.FacilityCatalogGateway;
import com.whatif.facility.catalog.FacilityCatalog;
import com.whatif.facility.jdbc.JdbcFacilityCatalog;
import com.whatif.facility.jdbc.JdbcFacilityCatalogGateway;
import com.whatif.facility.stub.InMemoryFacilityCatalog;
import com.whatif.facility.stub.InMemoryFacilityCatalogGateway;
import com.whatif.scenario.api.ScenarioValidator;
import com.whatif.scenario.stub.BasicScenarioValidator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.Map;

/**
 * B1 담당(backend/backend1/wiring). B1 인터페이스 5개의 Bean 조립. B2 코드는 인터페이스 타입으로만 주입받는다.
 * B2 app이 com.whatif 패키지를 스캔하면 자동으로 등록된다(@SpringBootApplication(scanBasePackages = "com.whatif")).
 * InternalAiClient는 whatif.ai.client로 fixture(stub)/http를, FacilityCatalog·Gateway는 whatif.facility.gateway로 memory(stub)/jdbc를 고른다. 나머지는 아직 stub. 실제 구현으로 바꿀 때 B1이 이 파일만 고친다(B2 코드 변경 없음).
 * 주의: Spring Boot 4는 Jackson 3(tools.jackson.*)을 쓴다. 네트워크 차단 환경에서 만들어 컴파일 미확인.
 */
@Configuration(proxyBeanMethods = false)
public class B1Beans {

    /**
     * B1 내부(P02·P03용). B2는 쓰지 않는다.
     * whatif.facility.gateway(WHATIF_FACILITY_GATEWAY): memory(기본, MOCK 시설 1개) | jdbc(facility_master). 모르는 값이면 기동 실패.
     * jdbc는 DataSource Bean(B2 app의 spring.datasource)이 필요하고 없으면 기동 실패.
     */
    @Bean FacilityCatalog facilityCatalog(Environment env, ObjectProvider<DataSource> dataSource) {
        return switch (facilityGateway(env)) {
            case "memory" -> new InMemoryFacilityCatalog();
            case "jdbc" -> {
                DataSource ds = dataSource.getIfAvailable();
                if (ds == null) throw new IllegalStateException("whatif.facility.gateway=jdbc인데 DataSource Bean이 없습니다");
                yield new JdbcFacilityCatalog(JdbcClient.create(ds),
                        DataMode.valueOf(env.getProperty("whatif.data-mode", "MOCK").trim()));
            }
            default -> throw new IllegalStateException("whatif.facility.gateway는 memory 또는 jdbc여야 합니다: " + facilityGateway(env));
        };
    }

    /** P02·P03과 B2가 같은 시설 데이터를 본다(같은 FacilityCatalog를 감싼다). */
    @Bean FacilityCatalogGateway facilityCatalogGateway(FacilityCatalog catalog) {
        return catalog instanceof JdbcFacilityCatalog jdbc ? new JdbcFacilityCatalogGateway(jdbc) : new InMemoryFacilityCatalogGateway(catalog);
    }

    private static String facilityGateway(Environment env) {
        return env.getProperty("whatif.facility.gateway", "memory").trim();
    }

    @Bean ScenarioValidator scenarioValidator() { return new BasicScenarioValidator(); }

    @Bean CanonicalHasher canonicalHasher() { return new Sha256CanonicalHasher(); }

    @Bean AiResultValidator aiResultValidator() { return new EnvelopeAiResultValidator(); }

    /**
     * whatif.ai.client(WHATIF_AI_CLIENT): fixture(기본) | http. 모르는 값이면 기동 실패.
     * http는 whatif.ai.base-url·internal-api-key(AI_BASE_URL·AI_INTERNAL_API_KEY)가 필요하고 키가 비어 있으면 기동 실패.
     */
    @Bean InternalAiClient internalAiClient(Environment env) {
        String client = env.getProperty("whatif.ai.client", "fixture").trim();
        return switch (client) {
            case "fixture" -> {
                Map<String, Object> prediction = loadMockPrediction();
                yield new FixtureInternalAiClient(() -> prediction);
            }
            case "http" -> new HttpInternalAiClient(aiClientSettings(env));
            default -> throw new IllegalStateException("whatif.ai.client는 fixture 또는 http여야 합니다: " + client);
        };
    }

    static AiClientSettings aiClientSettings(Environment env) {
        String baseUrl = env.getProperty("whatif.ai.base-url");
        if (baseUrl == null || baseUrl.isBlank()) throw new IllegalStateException("whatif.ai.base-url(AI_BASE_URL)이 비어 있습니다");
        return new AiClientSettings(URI.create(baseUrl.trim()), env.getProperty("whatif.ai.internal-api-key"),
                duration(env, "whatif.ai.connect-timeout", AiClientSettings.DEFAULT_CONNECT),
                duration(env, "whatif.ai.read-timeout", AiClientSettings.DEFAULT_READ),
                duration(env, "whatif.ai.structure-read-timeout", AiClientSettings.DEFAULT_STRUCTURE_READ));
    }

    private static Duration duration(Environment env, String key, Duration fallback) {
        String v = env.getProperty(key);
        return v == null || v.isBlank() ? fallback : DurationStyle.detectAndParse(v.trim());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> loadMockPrediction() {
        try (InputStream in = new ClassPathResource("fixtures/mock/17_internal_job_result.json").getInputStream()) {
            Map<String, Object> root = JsonMapper.builder().build().readValue(in, Map.class);
            return (Map<String, Object>) root.get("prediction");
        } catch (Exception e) {
            throw new IllegalStateException("MOCK fixture 로드 실패", e);
        }
    }
}
