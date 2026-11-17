-- Fixed, DB-wide demo budget. Restart/config changes cannot raise these ceilings.
CREATE TABLE openai_interview_budget (
    budget_id integer PRIMARY KEY CHECK (budget_id = 1),
    max_calls integer NOT NULL CHECK (max_calls > 0),
    max_cost_usd numeric(20,8) NOT NULL CHECK (max_cost_usd > 0),
    used_calls bigint NOT NULL DEFAULT 0 CHECK (used_calls >= 0),
    committed_usd numeric(20,8) NOT NULL DEFAULT 0 CHECK (committed_usd >= 0)
);
INSERT INTO openai_interview_budget(budget_id,max_calls,max_cost_usd) VALUES (1,3,0.05);

CREATE TABLE openai_interview_attempt (
    simulation_id varchar(100) PRIMARY KEY,
    fingerprint varchar(64) NOT NULL,
    model varchar(80) NOT NULL,
    n_personas integer NOT NULL CHECK (n_personas BETWEEN 4 AND 24),
    ordinal bigint NOT NULL UNIQUE,
    state varchar(20) NOT NULL CHECK (state IN ('SENT','COMPLETED','FAILED','UNCERTAIN','LEGACY')),
    reserve_usd numeric(20,8) NOT NULL CHECK (reserve_usd >= 0),
    committed_usd numeric(20,8) NOT NULL CHECK (committed_usd >= 0),
    usage_known boolean NOT NULL DEFAULT false,
    prompt_tokens bigint CHECK (prompt_tokens >= 0),
    completion_tokens bigint CHECK (completion_tokens >= 0),
    estimated_cost_usd numeric(20,8) CHECK (estimated_cost_usd >= 0),
    outcome varchar(80),
    result_jsonb jsonb,
    created_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz
);
-- No FK: removing a simulation must not refund a paid/uncertain call or reset the budget.
-- Existing successful OpenAI results count too. Historical usage is not stored in P08,
-- so hold a conservative $0.05 reserve each, NOT an asserted historical charge.
WITH old AS (
    SELECT simulation_id,
      coalesce(public_result_jsonb->'compatibility_result',public_result_jsonb)
        #> '{ai_insights,extensions,blocks,interview}' AS iv
    FROM simulation_result
), confirmed AS (
    SELECT *, row_number() OVER (ORDER BY simulation_id) AS ordinal
    FROM old WHERE iv->>'status'='COMPLETED' AND iv->>'meaningful'='true'
      AND iv->>'provider' IN ('openai:gpt-6-luna','openai:gpt-6.1-terra')
      AND iv->>'n_personas' ~ '^(4|5|6|7|8|9|1[0-9]|2[0-4])$'
)
INSERT INTO openai_interview_attempt(simulation_id,fingerprint,model,n_personas,ordinal,state,
    reserve_usd,committed_usd,outcome,result_jsonb)
SELECT simulation_id,repeat('0',64),substring(iv->>'provider' from 8),(iv->>'n_personas')::integer,
    ordinal,'LEGACY',0.05,0.05,'LEGACY_USAGE_UNKNOWN',iv FROM confirmed;
UPDATE openai_interview_budget SET used_calls=(SELECT count(*) FROM openai_interview_attempt),
    committed_usd=coalesce((SELECT sum(committed_usd) FROM openai_interview_attempt),0);
