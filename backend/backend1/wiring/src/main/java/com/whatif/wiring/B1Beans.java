package com.whatif.wiring;

import com.whatif.aiclient.api.AiResultValidator;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.stub.EnvelopeAiResultValidator;
import com.whatif.aiclient.stub.FixtureInternalAiClient;
import com.whatif.common.hash.CanonicalHasher;
import com.whatif.common.hash.Sha256CanonicalHasher;
import com.whatif.facility.api.FacilityCatalogGateway;
import com.whatif.facility.catalog.FacilityCatalog;
import com.whatif.facility.stub.InMemoryFacilityCatalog;
import com.whatif.facility.stub.InMemoryFacilityCatalogGateway;
import com.whatif.scenario.api.ScenarioValidator;
import com.whatif.scenario.stub.BasicScenarioValidator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.util.Map;

/**
 * B1 담당(backend/backend1/wiring). B1 인터페이스 5개의 Bean 조립. B2 코드는 인터페이스 타입으로만 주입받는다.
 * B2 app이 com.whatif 패키지를 스캔하면 자동으로 등록된다(@SpringBootApplication(scanBasePackages = "com.whatif")).
 * 지금은 stub. 실제 구현으로 바꿀 때 B1이 이 파일만 고친다(B2 코드 변경 없음).
 * 주의: Spring Boot 4는 Jackson 3(tools.jackson.*)을 쓴다. 네트워크 차단 환경에서 만들어 컴파일 미확인.
 */
@Configuration(proxyBeanMethods = false)
public class B1Beans {

    /** B1 내부(P02·P03용). B2는 쓰지 않는다. */
    @Bean FacilityCatalog facilityCatalog() { return new InMemoryFacilityCatalog(); }

    @Bean FacilityCatalogGateway facilityCatalogGateway(FacilityCatalog catalog) { return new InMemoryFacilityCatalogGateway(catalog); }

    @Bean ScenarioValidator scenarioValidator() { return new BasicScenarioValidator(); }

    @Bean CanonicalHasher canonicalHasher() { return new Sha256CanonicalHasher(); }

    @Bean AiResultValidator aiResultValidator() { return new EnvelopeAiResultValidator(); }

    @Bean InternalAiClient internalAiClient() {
        Map<String, Object> prediction = loadMockPrediction();
        return new FixtureInternalAiClient(() -> prediction);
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
