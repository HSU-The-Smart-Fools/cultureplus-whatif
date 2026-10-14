-- 낙관적 잠금 갱신: 읽어 둔 version(:ver)이 그대로이고 비종료 상태일 때만 progress를 바꾼다.
-- 출력: R|:who|<갱신 행 수>
-- :hold가 true면 갱신 후 게이트를 기다리며 행 잠금을 유지하고, 게이트가 풀리면 :endtx(COMMIT 또는 ROLLBACK)로 끝낸다.
SET lock_timeout = '30s';
BEGIN;
WITH u AS (
    UPDATE simulation SET progress = :prog, version = version + 1
    WHERE simulation_id = :'sid' AND version = :ver AND status IN ('QUEUED', 'RUNNING')
    RETURNING 1)
SELECT 'R|' || :'who' || '|' || count(*) FROM u;
\if :hold
SELECT pg_advisory_lock(:gate);
\endif
:endtx;
