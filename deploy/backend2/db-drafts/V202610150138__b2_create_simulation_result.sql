-- [DRAFT] Backend2 소유 테이블: simulation_result (검증된 AI 결과 영구 저장)
-- 기준: 통합설계서 v1.3 부록 D 5·8, CONTRACT.md v1.3 5·8장
-- 결과 INSERT와 simulation의 COMPLETED/FALLBACK 전환은 한 트랜잭션에서 커밋한다(애플리케이션 책임).

CREATE TABLE simulation_result (
    simulation_id        varchar(100) NOT NULL,
    -- P08이 그대로 반환하는 SimulationResult
    public_result_jsonb  jsonb        NOT NULL,
    -- I05 AIJobResult 원본
    ai_result_jsonb      jsonb        NOT NULL,
    saved_at             timestamptz  NOT NULL,

    -- Simulation 하나에 Result 하나 (PK = FK)
    CONSTRAINT pk_simulation_result PRIMARY KEY (simulation_id),
    CONSTRAINT fk_simulation_result_simulation FOREIGN KEY (simulation_id) REFERENCES simulation (simulation_id),

    CONSTRAINT ck_simulation_result_public_type CHECK (jsonb_typeof(public_result_jsonb) = 'object'),
    CONSTRAINT ck_simulation_result_ai_type CHECK (jsonb_typeof(ai_result_jsonb) = 'object')
);
