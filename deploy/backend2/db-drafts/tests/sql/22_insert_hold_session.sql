-- 세션 A: Idempotency-Key 'race_key_0001'로 접수 INSERT 후 커밋 전 hold_seconds 동안 대기
BEGIN;
SELECT t_accept_sql('RACE_A', 'CP3', 'race_key_0001') \gexec
SELECT pg_sleep(:hold_seconds);
COMMIT;
