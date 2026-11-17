package com.whatif.app.web;

import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.common.DataMode;
import com.whatif.common.hash.CanonicalHasher;
import com.whatif.facility.api.FacilityCatalogGateway;
import com.whatif.scenario.api.ScenarioValidator;
import com.whatif.simulation.admission.AdmissionSettings;
import com.whatif.simulation.admission.SimulationAdmissionService;
import com.whatif.simulation.persistence.PlanRepository;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationResultRepository;
import com.whatif.simulation.result.SimulationResultQueryService;
import com.whatif.simulation.status.PollAfterPolicy;
import com.whatif.simulation.status.SimulationStatusQueryService;
import com.whatif.simulation.structure.StructureService;
import com.whatif.simulation.validation.AiPrecheck;
import com.whatif.simulation.validation.ForecastOriginPolicy;
import com.whatif.simulation.validation.ScenarioPreparer;
import com.whatif.simulation.validation.ScenarioValidationService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;

/**
 * P05 부품 조립. B1 부품(ScenarioValidator, FacilityCatalogGateway, InternalAiClient)은 B1Beans의 Bean을 인터페이스로 받는다.
 * data_mode는 B1과 같은 whatif.data-mode, MOCK 시험용 고정 기준일은 whatif.demo-forecast-origin(비우면 서울 오늘).
 * ScenarioPreparer·AiPrecheck·ForecastOriginPolicy는 P06에서 그대로 재사용한다.
 */
@Configuration(proxyBeanMethods = false)
public class ValidationConfiguration {

    @Bean
    ForecastOriginPolicy forecastOriginPolicy(@Value("${whatif.data-mode:MOCK}") DataMode dataMode,
                                              @Value("${whatif.demo-forecast-origin:}") String demoForecastOrigin) {
        LocalDate demo = demoForecastOrigin == null || demoForecastOrigin.isBlank() ? null : LocalDate.parse(demoForecastOrigin);
        return new ForecastOriginPolicy(dataMode, demo, Clock.systemUTC());
    }

    @Bean
    ScenarioPreparer scenarioPreparer(ScenarioValidator scenarioValidator, FacilityCatalogGateway facilities,
                                      PlanRepository plans) {
        return new ScenarioPreparer(scenarioValidator, facilities, plans);
    }

    @Bean
    AiPrecheck aiPrecheck(InternalAiClient ai) {
        return new AiPrecheck(ai);
    }

    @Bean
    ScenarioValidationService scenarioValidationService(ScenarioPreparer preparer, AiPrecheck precheck,
                                                        ForecastOriginPolicy policy) {
        return new ScenarioValidationService(preparer, precheck, policy);
    }

    /** P04. 설명 구조화 + DRAFT Plan. data_mode는 P05·P06과 같은 정책 값. */
    @Bean
    StructureService structureService(InternalAiClient ai, PlanRepository plans, ForecastOriginPolicy policy) {
        return new StructureService(ai, plans, policy.dataMode(), Clock.systemUTC());
    }

    /** P07. 읽기 전용 상태 조회. 진행 중 poll_after_ms는 P06과 같은 설정값. */
    @Bean
    SimulationStatusQueryService simulationStatusQueryService(SimulationRepository simulations,
                                                              @Value("${whatif.simulation.poll-after-ms:2000}") int pollAfterMs) {
        return new SimulationStatusQueryService(simulations, new PollAfterPolicy(pollAfterMs));
    }

    /**
     * P08. 읽기 전용 결과 조회. whatif.ai.lg-insights.public-release(기본 false)가 false면 LG U+ 기반 참고 분석을
     * 응답에서 빼고 "공개 승인 전 보류" 사유로 표시한다. 저장된 결과는 그대로 두므로 true로 바꾸면 바로 다시 보인다.
     */
    @Bean
    SimulationResultQueryService simulationResultQueryService(SimulationRepository simulations,
                                                              SimulationResultRepository results,
                                                              @Value("${whatif.ai.lg-insights.public-release:false}") boolean lgPublicRelease) {
        return new SimulationResultQueryService(simulations, results,
                new com.whatif.simulation.result.LgInsightPublication(lgPublicRelease));
    }

    /** P06. 접수 트랜잭션은 Repository와 같은 DataSource의 트랜잭션 매니저로 만든다. */
    @Bean
    SimulationAdmissionService simulationAdmissionService(ScenarioPreparer preparer, AiPrecheck precheck,
                                                          ForecastOriginPolicy policy, CanonicalHasher hasher,
                                                          PlanRepository plans, SimulationRepository simulations,
                                                          PlatformTransactionManager transactionManager,
                                                          @Value("${whatif.simulation.deadline:180s}") Duration deadline,
                                                          @Value("${whatif.simulation.poll-after-ms:2000}") int pollAfterMs) {
        return new SimulationAdmissionService(preparer, precheck, policy, hasher, plans, simulations,
                new TransactionTemplate(transactionManager), new AdmissionSettings(deadline, pollAfterMs), Clock.systemUTC());
    }
}
