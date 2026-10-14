-- 종료 상태 보호 (t_race, 단일 세션). 시작: TD_C COMPLETED, TD_F FALLBACK, TD_U UNSUPPORTED, TD_X FAILED, 모두 DONE·version 3.
-- 늦은 worker는 읽어 둔 version과 비종료 조건으로만 갱신한다. 위반 시험은 의도한 CHECK 하나만 어기도록 나머지는 정상값으로 둔다.

\echo '## 10. terminal 보호 (C4, 단일 세션)'
SELECT t_check('시작 상태: 종료 4건 모두 DONE, 완료 계열은 결과 있음',
  (SELECT count(*) FROM simulation WHERE simulation_id IN ('TD_C', 'TD_F', 'TD_U', 'TD_X') AND dispatch_state = 'DONE' AND version = 3) = 4
  AND (SELECT count(*) FROM simulation_result WHERE simulation_id IN ('TD_C', 'TD_F')) = 2);

WITH u AS (UPDATE simulation SET status = 'RUNNING', progress = 50, current_step = 'PREDICT', dispatch_state = 'POLLING',
             error_jsonb = NULL, failed_step = NULL, version = version + 1
           WHERE simulation_id = 'TD_C' AND version = 3 AND status IN ('QUEUED', 'RUNNING') RETURNING 1)
SELECT t_check('COMPLETED: 늦은 worker의 RUNNING·POLLING 복귀(조건부) 0건', count(*) = 0) FROM u;
WITH u AS (UPDATE simulation SET status = 'RUNNING', progress = 50, current_step = 'PREDICT', dispatch_state = 'POLLING',
             version = version + 1
           WHERE simulation_id = 'TD_F' AND version = 3 AND status IN ('QUEUED', 'RUNNING') RETURNING 1)
SELECT t_check('FALLBACK: 늦은 worker의 RUNNING·POLLING 복귀(조건부) 0건', count(*) = 0) FROM u;
WITH u AS (UPDATE simulation SET status = 'RUNNING', progress = 50, current_step = 'PREDICT', dispatch_state = 'POLLING',
             error_jsonb = NULL, version = version + 1
           WHERE simulation_id = 'TD_U' AND version = 3 AND status IN ('QUEUED', 'RUNNING') RETURNING 1)
SELECT t_check('UNSUPPORTED: 늦은 worker의 RUNNING·POLLING 복귀(조건부) 0건', count(*) = 0) FROM u;
WITH u AS (UPDATE simulation SET status = 'RUNNING', progress = 50, current_step = 'PREDICT', dispatch_state = 'PENDING',
             error_jsonb = NULL, failed_step = NULL, version = version + 1
           WHERE simulation_id = 'TD_X' AND version = 3 AND status IN ('QUEUED', 'RUNNING') RETURNING 1)
SELECT t_check('FAILED: 늦은 worker의 RUNNING·PENDING 복귀(조건부) 0건', count(*) = 0) FROM u;

SELECT t_expect_violation('COMPLETED 유지한 채 dispatch_state POLLING 복귀 거절',
  $$UPDATE simulation SET dispatch_state = 'POLLING' WHERE simulation_id = 'TD_C'$$, '23514', 'ck_simulation_dispatch_done');
SELECT t_expect_violation('FALLBACK 유지한 채 dispatch_state POLLING 복귀 거절',
  $$UPDATE simulation SET dispatch_state = 'POLLING' WHERE simulation_id = 'TD_F'$$, '23514', 'ck_simulation_dispatch_done');
SELECT t_expect_violation('UNSUPPORTED 유지한 채 dispatch_state PENDING 복귀 거절',
  $$UPDATE simulation SET dispatch_state = 'PENDING', ai_job_id = NULL WHERE simulation_id = 'TD_U'$$, '23514', 'ck_simulation_dispatch_done');
SELECT t_expect_violation('FAILED 유지한 채 dispatch_state PENDING 복귀 거절',
  $$UPDATE simulation SET dispatch_state = 'PENDING' WHERE simulation_id = 'TD_X'$$, '23514', 'ck_simulation_dispatch_done');

SELECT t_expect_violation('COMPLETED 결과를 다른 worker가 다시 INSERT 거절',
  $$INSERT INTO simulation_result (simulation_id, public_result_jsonb, ai_result_jsonb, saved_at)
    VALUES ('TD_C', '{"by":"other"}', '{}', now())$$, '23505', 'pk_simulation_result');
WITH i AS (INSERT INTO simulation_result (simulation_id, public_result_jsonb, ai_result_jsonb, saved_at)
           VALUES ('TD_F', '{"by":"other"}', '{}', now()) ON CONFLICT (simulation_id) DO NOTHING RETURNING 1)
SELECT t_check('FALLBACK 결과 조건부 저장(ON CONFLICT DO NOTHING) 0건', count(*) = 0) FROM i;

SELECT t_check('최종: 종료 4건 상태·version·DONE 그대로, 결과 내용 원본 유지',
  (SELECT string_agg(simulation_id || ':' || status || ':' || dispatch_state || ':' || version, ',' ORDER BY simulation_id)
     FROM simulation WHERE simulation_id IN ('TD_C', 'TD_F', 'TD_U', 'TD_X'))
    = 'TD_C:COMPLETED:DONE:3,TD_F:FALLBACK:DONE:3,TD_U:UNSUPPORTED:DONE:3,TD_X:FAILED:DONE:3'
  AND (SELECT count(*) FROM simulation_result WHERE simulation_id IN ('TD_C', 'TD_F') AND public_result_jsonb = '{"by":"orig"}') = 2);
