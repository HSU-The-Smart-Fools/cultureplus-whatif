-- worker 한 개의 claim 트랜잭션. psql 변수 hold_seconds 동안 행 잠금을 유지한다.
BEGIN;
SELECT 'CLAIMED|' || simulation_id
FROM simulation
WHERE status IN ('QUEUED', 'RUNNING')
  AND next_attempt_at <= now()
  AND (lease_until IS NULL OR lease_until < now())
ORDER BY simulation_id
LIMIT 1
FOR UPDATE SKIP LOCKED;
SELECT pg_sleep(:hold_seconds);
COMMIT;
