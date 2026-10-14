-- 동시성 시험용 데이터 (별도 테스트 DB)
-- CS1, CS2: claim 대상 QUEUED 작업 / CP3, CP4: 같은 Idempotency-Key 경쟁 INSERT용 Plan
INSERT INTO plan (plan_id, version, state, scenario_jsonb, created_at, sealed_at)
SELECT 'CP' || g, 1, 'SEALED', '{}', now(), now() FROM generate_series(1, 4) AS g;

SELECT t_accept_sql('CS1', 'CP1', 'ckey_00000001') \gexec
SELECT t_accept_sql('CS2', 'CP2', 'ckey_00000002') \gexec
