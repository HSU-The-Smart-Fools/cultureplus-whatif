-- 늦은 worker(TD_R, 읽어 둔 version 5): deadline 초과로 FAILED·DONE 처리를 시도한다.
-- 완료 처리 트랜잭션이 행을 잡고 있으면 기다리고, 커밋 후 조건(version·비종료)을 다시 평가해 0건이어야 한다.
-- 출력: R|late_fail|<갱신 행 수>
SET lock_timeout = '30s';
WITH u AS (
    UPDATE simulation SET status = 'FAILED', current_step = NULL, failed_step = 'SAVE_RESULT', dispatch_state = 'DONE',
        error_jsonb = '{"code":"AI_TIMEOUT"}', lease_until = NULL, version = version + 1
    WHERE simulation_id = 'TD_R' AND version = 5 AND status IN ('QUEUED', 'RUNNING')
    RETURNING 1)
SELECT 'R|late_fail|' || count(*) FROM u;
