package com.whatif.app.web;

import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.common.DataMode;
import com.whatif.facility.api.FacilityCatalogGateway;
import com.whatif.scenario.api.ScenarioValidator;
import com.whatif.simulation.persistence.PlanRepository;
import com.whatif.simulation.validation.AiPrecheck;
import com.whatif.simulation.validation.ForecastOriginPolicy;
import com.whatif.simulation.validation.ScenarioPreparer;
import com.whatif.simulation.validation.ScenarioValidationService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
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
}
