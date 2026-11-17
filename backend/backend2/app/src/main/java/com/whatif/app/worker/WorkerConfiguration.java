package com.whatif.app.worker;

import com.whatif.aiclient.api.AiResultValidator;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.simulation.domain.simulation.RetryBackoff;
import com.whatif.simulation.persistence.PlanRepository;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationResultRepository;
import com.whatif.simulation.worker.SimulationWorker;
import com.whatif.simulation.worker.WorkerDependencies;
import com.whatif.simulation.worker.WorkerSettings;
import com.whatif.simulation.worker.SyncExecutionStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;

/**
 * DB worker 조립. whatif.worker.enabled=true일 때만 Bean과 스케줄이 생긴다(기본 꺼짐).
 * tick은 fixed delay라 앞 tick이 끝나기 전에 다음 tick이 시작되지 않는다(SimulationWorker도 겹침을 막는다).
 * InternalAiClient·AiResultValidator는 B1 wiring(B1Beans)이 준 Bean을 그대로 쓴다.
 * 결과 저장 트랜잭션은 Boot가 만든 DataSource 트랜잭션 매니저(Repository와 같은 DataSource)로 TransactionTemplate을 만든다.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "whatif.worker.enabled")
@EnableConfigurationProperties(WorkerProperties.class)
@EnableScheduling
public class WorkerConfiguration implements SchedulingConfigurer {

    private final WorkerProperties properties;
    private final SimulationWorker worker;

    public WorkerConfiguration(WorkerProperties properties, SimulationRepository simulations, PlanRepository plans,
                               SimulationResultRepository results, InternalAiClient ai, AiResultValidator validator,
                               PlatformTransactionManager transactionManager,
                               SyncExecutionStore syncStore,
                               @Value("${whatif.simulation.public-result-v14-enabled:false}") boolean publicV14Enabled) {
        this.properties = properties;
        this.worker = new SimulationWorker(
                new WorkerDependencies(simulations, plans, results, ai, validator, new TransactionTemplate(transactionManager)),
                new WorkerSettings(properties.maxConcurrentJobs(), properties.lease(), properties.pollInterval(),
                        new RetryBackoff(properties.retryInitial(), properties.retryMax()), properties.i03ResendAllowed()),
                Clock.systemUTC(), publicV14Enabled,syncStore);
    }

    @Bean(destroyMethod = "close")
    SimulationWorker simulationWorker() {
        return worker;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(worker::runOnce, properties.tick());
    }
}
