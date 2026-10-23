-- worker claim 한 번: 짧은 트랜잭션에서 SKIP LOCKED로 :sid를 잡고 lease_until·version을 갱신한다(C4: 소유권은 lease·version).
-- 출력: R|:who|<새 version> 또는 R|:who|none
-- :hold가 true면 COMMIT 전에 게이트(advisory lock :gate)를 기다리며 행 잠금을 유지한다.
SET lock_timeout = '30s';
BEGIN;
WITH c AS (
    SELECT simulation_id FROM simulation
    WHERE simulation_id = :'sid' AND status IN ('QUEUED', 'RUNNING') AND next_attempt_at <= now()
      AND (lease_until IS NULL OR lease_until < now())
    FOR UPDATE SKIP LOCKED),
u AS (
    UPDATE simulation s SET lease_until = now() + interval '30 seconds', version = s.version + 1
    FROM c WHERE s.simulation_id = c.simulation_id
    RETURNING s.version)
SELECT 'R|' || :'who' || '|' || coalesce((SELECT max(version)::text FROM u), 'none');
\if :hold
SELECT pg_advisory_lock(:gate);
\endif
COMMIT;
