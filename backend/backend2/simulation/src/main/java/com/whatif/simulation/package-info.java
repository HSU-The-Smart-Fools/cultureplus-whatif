/**
 * B2 담당(backend/backend2/simulation). P04~P08, Idempotency, DB worker, 상태 전이.
 * B1 부품은 인터페이스 5개(FacilityCatalogGateway, ScenarioValidator, CanonicalHasher,
 * InternalAiClient, AiResultValidator)로만 주입받는다.
 * 하위 패키지는 기능을 만들 때 추가한다: plan, run(Simulation), result(SimulationResult), worker.
 */
package com.whatif.simulation;
