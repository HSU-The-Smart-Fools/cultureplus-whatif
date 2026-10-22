package com.whatif.simulation.worker;

import com.whatif.aiclient.api.AiResultValidator;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.simulation.persistence.PlanRepository;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationResultRepository;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;

/**
 * worker가 쓰는 부품. B1 부품(InternalAiClient, AiResultValidator)은 인터페이스로만 받는다.
 *
 * @param tx 결과 INSERT + 완료 전환을 묶는 트랜잭션. Repository들과 같은 DataSource의 트랜잭션 매니저여야 한다
 */
public record WorkerDependencies(SimulationRepository simulations, PlanRepository plans,
                                 SimulationResultRepository results, InternalAiClient ai, AiResultValidator validator,
                                 TransactionTemplate tx) {

    public WorkerDependencies {
        Objects.requireNonNull(simulations, "simulations");
        Objects.requireNonNull(plans, "plans");
        Objects.requireNonNull(results, "results");
        Objects.requireNonNull(ai, "ai");
        Objects.requireNonNull(validator, "validator");
        Objects.requireNonNull(tx, "tx");
    }
}
