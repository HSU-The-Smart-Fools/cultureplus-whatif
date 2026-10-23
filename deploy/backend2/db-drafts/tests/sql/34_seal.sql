-- P06 봉인: DRAFT Plan PD_R을 조건부 UPDATE(state='DRAFT')로 SEALED로 바꾸고 Simulation을 접수한다.
-- 출력: R|:who|<봉인 행 수>
-- :hold=true(먼저 온 요청): 봉인·접수 후 게이트를 기다렸다가 COMMIT.
-- :hold=false(뒤에 온 요청): 봉인이 0건이어도 접수를 시도해 plan_id UNIQUE가 두 번째 Simulation을 막는지 확인한다.
SET lock_timeout = '30s';
BEGIN;
WITH u AS (
    UPDATE plan SET state = 'SEALED', scenario_jsonb = jsonb_build_object('by', :'who'), sealed_at = now()
    WHERE plan_id = 'PD_R' AND state = 'DRAFT'
    RETURNING 1)
SELECT 'R|' || :'who' || '|' || count(*) FROM u;
\if :hold
SELECT t_accept_sql(:'sid', 'PD_R', :'key') \gexec
SELECT pg_advisory_lock(:gate);
\else
SELECT t_expect_violation('봉인 경쟁: 뒤에 온 요청의 Simulation 접수는 plan_id UNIQUE로 거절',
    t_accept_sql(:'sid', 'PD_R', :'key'), '23505', 'uq_simulation_plan_id');
\endif
COMMIT;
