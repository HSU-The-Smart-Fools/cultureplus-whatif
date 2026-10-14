-- 완료 처리 worker(TD_R, version 5): 결과 INSERT와 COMPLETED·DONE 전환을 한 트랜잭션에서 하고 게이트를 기다렸다가 COMMIT.
-- 출력: R|finish|<상태 갱신 행 수>
SET lock_timeout = '30s';
BEGIN;
INSERT INTO simulation_result (simulation_id, public_result_jsonb, ai_result_jsonb, saved_at)
VALUES ('TD_R', '{"by":"finish"}', '{}', now());
WITH u AS (
    UPDATE simulation SET status = 'COMPLETED', progress = 100, current_step = NULL, dispatch_state = 'DONE',
        lease_until = NULL, version = version + 1
    WHERE simulation_id = 'TD_R' AND version = 5 AND status IN ('QUEUED', 'RUNNING')
    RETURNING 1)
SELECT 'R|finish|' || count(*) FROM u;
SELECT pg_advisory_lock(:gate);
COMMIT;
