-- 단일 세션 시험. run-db-tests.ps1이 ON_ERROR_STOP=1로 실행한다.
-- 판정 줄(PASS/FAIL) 외의 예상치 못한 SQL 오류는 스크립트를 중단시키고 실패로 처리된다.
-- C1~C5는 B1·B2 합의 기준(CONTRACT 1.3.1 반영 전)이다. 미확정 항목(QUEUED current_step, UNSUPPORTED steps·error)은
-- 현재 SQL이 허용하는 동작만 확인하고 계약 확정으로 취급하지 않는다.
-- 위반 시험은 의도한 CHECK 하나만 어기도록 나머지 컬럼을 정상값으로 둔다(PostgreSQL은 CHECK를 이름순으로 평가한다).

\echo '## 0. 스키마 구조'
SELECT t_check('PK 3 / FK 2 / UNIQUE 3 이름과 개수',
  (SELECT string_agg(conname, ',' ORDER BY conname) FROM pg_constraint
    WHERE connamespace = 'public'::regnamespace AND contype IN ('p', 'f', 'u'))
  = 'fk_simulation_plan,fk_simulation_result_simulation,pk_plan,pk_simulation,pk_simulation_result,uq_simulation_ai_job_id,uq_simulation_idempotency_key,uq_simulation_plan_id');
SELECT t_check('부분 인덱스 ix_simulation_claim / ix_simulation_deadline 존재',
  (SELECT count(*) FROM pg_indexes WHERE schemaname = 'public'
    AND indexname IN ('ix_simulation_claim', 'ix_simulation_deadline') AND indexdef LIKE '%WHERE%') = 2);
SELECT t_check('C2: steps_jsonb 없음, failed_step varchar(12) NULL 허용',
  NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_name = 'simulation' AND column_name = 'steps_jsonb')
  AND EXISTS (SELECT 1 FROM information_schema.columns WHERE table_name = 'simulation' AND column_name = 'failed_step'
                AND data_type = 'character varying' AND character_maximum_length = 12 AND is_nullable = 'YES'));
SELECT t_check('C1~C5 CHECK 8개 존재',
  (SELECT count(*) FROM pg_constraint WHERE connamespace = 'public'::regnamespace AND contype = 'c' AND conname IN (
    'ck_plan_structure_pair', 'ck_plan_no_structure_empty_attributes',
    'ck_simulation_failed_step', 'ck_simulation_failed_step_required', 'ck_simulation_failed_step_forbidden',
    'ck_simulation_dispatch_done', 'ck_simulation_dispatch_pending_no_job', 'ck_simulation_dispatch_polling_has_job')) = 8);
SELECT t_check('C3: request_id varchar(100) NOT NULL',
  EXISTS (SELECT 1 FROM information_schema.columns WHERE table_name = 'simulation' AND column_name = 'request_id'
            AND data_type = 'character varying' AND character_maximum_length = 100 AND is_nullable = 'NO'));

\echo '## 1. plan (C5)'
SELECT t_expect_ok('SEALED plan P1~P6 생성 (P04 없는 경로, 원문 NULL)',
  t_sealed_plan_sql('P1') || ';' || t_sealed_plan_sql('P2') || ';' || t_sealed_plan_sql('P3') || ';' ||
  t_sealed_plan_sql('P4') || ';' || t_sealed_plan_sql('P5') || ';' || t_sealed_plan_sql('P6'));
SELECT t_check('직접 SEALED: attributes_jsonb 생략 시 DEFAULT [], 원문·사전 버전 NULL',
  (SELECT attributes_jsonb = '[]'::jsonb AND structure_input_jsonb IS NULL AND dictionary_version IS NULL
     FROM plan WHERE plan_id = 'P1'));
SELECT t_expect_ok('DRAFT plan 생성 (P04: 원문·후보·사전 버전)',
  $$INSERT INTO plan (plan_id, version, state, structure_input_jsonb, attributes_jsonb, dictionary_version, created_at)
    VALUES ('PD', 1, 'DRAFT', '{}', '[]', 'dict_v1', now())$$);
SELECT t_expect_violation('SEALED인데 scenario 없음',
  $$INSERT INTO plan (plan_id, version, state, created_at, sealed_at) VALUES ('PX', 1, 'SEALED', now(), now())$$,
  '23514', 'ck_plan_sealed');
SELECT t_expect_violation('SEALED인데 sealed_at 없음',
  $$INSERT INTO plan (plan_id, version, state, scenario_jsonb, created_at) VALUES ('PX', 1, 'SEALED', '{}', now())$$,
  '23514', 'ck_plan_sealed');
SELECT t_expect_violation('DRAFT인데 원문·사전 버전 없음',
  $$INSERT INTO plan (plan_id, version, state, created_at) VALUES ('PX', 1, 'DRAFT', now())$$,
  '23514', 'ck_plan_draft_structure');
SELECT t_expect_violation('DRAFT인데 scenario 존재',
  $$INSERT INTO plan (plan_id, version, state, structure_input_jsonb, dictionary_version, scenario_jsonb, created_at)
    VALUES ('PX', 1, 'DRAFT', '{}', 'dict_v1', '{}', now())$$,
  '23514', 'ck_plan_sealed');
SELECT t_expect_violation('DRAFT인데 sealed_at 존재',
  $$INSERT INTO plan (plan_id, version, state, structure_input_jsonb, dictionary_version, created_at, sealed_at)
    VALUES ('PX', 1, 'DRAFT', '{}', 'dict_v1', now(), now())$$,
  '23514', 'ck_plan_sealed');
SELECT t_expect_violation('원문만 있고 사전 버전 NULL (SEALED)',
  $$INSERT INTO plan (plan_id, version, state, structure_input_jsonb, scenario_jsonb, created_at, sealed_at)
    VALUES ('PX', 1, 'SEALED', '{}', '{}', now(), now())$$,
  '23514', 'ck_plan_structure_pair');
SELECT t_expect_violation('사전 버전만 있고 원문 NULL (SEALED)',
  $$INSERT INTO plan (plan_id, version, state, dictionary_version, scenario_jsonb, created_at, sealed_at)
    VALUES ('PX', 1, 'SEALED', 'dict_v1', '{}', now(), now())$$,
  '23514', 'ck_plan_structure_pair');
SELECT t_expect_violation('원문 없는 SEALED에 빈 배열 외 후보',
  $$INSERT INTO plan (plan_id, version, state, attributes_jsonb, scenario_jsonb, created_at, sealed_at)
    VALUES ('PX', 1, 'SEALED', '[{"attribute_id":"A1"}]', '{}', now(), now())$$,
  '23514', 'ck_plan_no_structure_empty_attributes');
SELECT t_expect_violation('attributes_jsonb 명시적 NULL 거절',
  $$INSERT INTO plan (plan_id, version, state, attributes_jsonb, scenario_jsonb, created_at, sealed_at)
    VALUES ('PX', 1, 'SEALED', NULL, '{}', now(), now())$$,
  '23502', 'attributes_jsonb');
SELECT t_expect_violation('attributes_jsonb 비배열 거절',
  $$INSERT INTO plan (plan_id, version, state, structure_input_jsonb, attributes_jsonb, dictionary_version, created_at)
    VALUES ('PX', 1, 'DRAFT', '{}', '{}', 'dict_v1', now())$$,
  '23514', 'ck_plan_attributes_type');
-- 정의 외 state는 ck_plan_sealed와 ck_plan_state를 동시에 위반한다.
-- PostgreSQL은 CHECK를 이름 순으로 평가하므로 먼저 걸리는 ck_plan_sealed가 보고된다(둘 다 거절).
SELECT t_expect_violation('정의 외 plan.state 거절 (ck_plan_sealed가 먼저 보고됨)',
  $$INSERT INTO plan (plan_id, version, state, scenario_jsonb, created_at, sealed_at) VALUES ('PX', 1, 'OPEN', '{}', now(), now())$$,
  '23514', 'ck_plan_sealed');
SELECT t_expect_violation('plan_id 중복', t_sealed_plan_sql('P1'), '23505', 'pk_plan');
SELECT t_expect_ok('DRAFT → SEALED 전환 (P04 원문·후보·사전 버전이 있는 Plan)',
  $$INSERT INTO plan (plan_id, version, state, structure_input_jsonb, attributes_jsonb, dictionary_version, created_at)
      VALUES ('PD2', 1, 'DRAFT', '{"program_name":"t"}', '[{"attribute_id":"A1"}]', 'dict_v1', now());
    UPDATE plan SET state = 'SEALED', scenario_jsonb = '{"s":1}', sealed_at = now()
      WHERE plan_id = 'PD2' AND state = 'DRAFT'$$);
SELECT t_check('DRAFT → SEALED 후 원문·후보·사전 버전 보존',
  (SELECT state = 'SEALED' AND structure_input_jsonb = '{"program_name":"t"}'::jsonb
      AND attributes_jsonb = '[{"attribute_id":"A1"}]'::jsonb AND dictionary_version = 'dict_v1'
      AND scenario_jsonb IS NOT NULL AND sealed_at IS NOT NULL
     FROM plan WHERE plan_id = 'PD2'));

\echo '## 2. 접수 (QUEUED INSERT, C1·C3·C4)'
SELECT t_expect_ok('QUEUED 접수 S1 (fallback 컬럼 생략)', t_accept_sql('S1', 'P1', 'key_00000001', NULL));
SELECT t_expect_ok('QUEUED 접수 S2 (fallback 1개)', t_accept_sql('S2', 'P2', 'key_00000002', '["model_fb_1"]'));
SELECT t_expect_ok('QUEUED 접수 S3~S6 (fallback 명시적 [])',
  t_accept_sql('S3', 'P3', 'key_00000003') || ';' || t_accept_sql('S4', 'P4', 'key_00000004') || ';' ||
  t_accept_sql('S5', 'P5', 'key_00000005') || ';' || t_accept_sql('S6', 'P6', 'key_00000006'));
SELECT t_check('next_attempt_at 생략 시 DEFAULT now()로 채워짐',
  (SELECT count(*) FROM simulation WHERE next_attempt_at IS NOT NULL AND next_attempt_at <= now()) = 6);
SELECT t_check('C1: fallback 생략 시 DEFAULT [] (S1)',
  (SELECT fallback_model_versions_jsonb = '[]'::jsonb FROM simulation WHERE simulation_id = 'S1'));
SELECT t_check('C1: fallback 명시 값 보존 (S2 ["model_fb_1"], S3 [])',
  (SELECT fallback_model_versions_jsonb = '["model_fb_1"]'::jsonb FROM simulation WHERE simulation_id = 'S2')
  AND (SELECT fallback_model_versions_jsonb = '[]'::jsonb FROM simulation WHERE simulation_id = 'S3'));
SELECT t_check('C4: 접수 직후 PENDING + ai_job_id NULL 허용 (6건)',
  (SELECT count(*) FROM simulation WHERE dispatch_state = 'PENDING' AND ai_job_id IS NULL) = 6);
SELECT t_expect_violation('next_attempt_at 명시적 NULL 거절',
  $$UPDATE simulation SET next_attempt_at = NULL WHERE simulation_id = 'S1'$$, '23502', 'next_attempt_at');
SELECT t_expect_violation('C1: fallback NULL 거절',
  $$UPDATE simulation SET fallback_model_versions_jsonb = NULL WHERE simulation_id = 'S1'$$, '23502', 'fallback_model_versions_jsonb');
SELECT t_expect_violation('C1: fallback 비배열 거절',
  $$UPDATE simulation SET fallback_model_versions_jsonb = '"m"' WHERE simulation_id = 'S1'$$, '23514', 'ck_simulation_fallback_versions_type');
SELECT t_check('C3: 최초 P06 request_id 저장',
  (SELECT count(*) FROM simulation WHERE request_id = 'REQ_TEST') = 6);
SELECT t_expect_violation('C3: request_id NULL 거절',
  $$UPDATE simulation SET request_id = NULL WHERE simulation_id = 'S1'$$, '23502', 'request_id');
SELECT t_expect_ok('C3: request_id 100자 허용 (시험 후 원복)',
  $$UPDATE simulation SET request_id = repeat('R', 100) WHERE simulation_id = 'S1';
    UPDATE simulation SET request_id = 'REQ_TEST' WHERE simulation_id = 'S1'$$);
SELECT t_expect_violation('C3: request_id 101자 거절 (varchar(100))',
  $$UPDATE simulation SET request_id = repeat('R', 101) WHERE simulation_id = 'S1'$$, '22001', '-');
SELECT t_expect_violation('동일 Idempotency-Key 중복 접수 차단',
  t_sealed_plan_sql('P9') || ';' || t_accept_sql('S9', 'P9', 'key_00000001'), '23505', 'uq_simulation_idempotency_key');
SELECT t_expect_violation('동일 Plan에 두 번째 Simulation 차단',
  t_accept_sql('S9', 'P1', 'key_00000099'), '23505', 'uq_simulation_plan_id');
SELECT t_expect_violation('simulation_id 중복 차단',
  t_sealed_plan_sql('P9') || ';' || t_accept_sql('S1', 'P9', 'key_00000098'), '23505', 'pk_simulation');
SELECT t_expect_violation('없는 plan 참조 차단 (FK)',
  t_accept_sql('S9', 'P_NONE', 'key_00000097'), '23503', 'fk_simulation_plan');
SELECT t_expect_violation('Idempotency-Key 형식 위반 (7자)',
  t_sealed_plan_sql('P9') || ';' || t_accept_sql('S9', 'P9', 'short7k'), '23514', 'ck_simulation_idempotency_key_format');
SELECT t_expect_violation('정의 외 data_mode',
  $$UPDATE simulation SET data_mode = 'TEST' WHERE simulation_id = 'S6'$$, '23514', 'ck_simulation_data_mode');

\echo '## 3. Worker claim / lease / 재시도'
SELECT t_check('접수 직후 6건 모두 claim 대상', (SELECT count(*) FROM t_claimable) = 6);
SET enable_seqscan = off;
SELECT t_check('claim 쿼리(FOR UPDATE SKIP LOCKED)가 ix_simulation_claim 사용',
  t_plan_uses($$SELECT simulation_id FROM simulation WHERE status IN ('QUEUED','RUNNING') AND next_attempt_at <= now()
                AND (lease_until IS NULL OR lease_until < now()) ORDER BY next_attempt_at LIMIT 10 FOR UPDATE SKIP LOCKED$$,
              'ix_simulation_claim'));
RESET enable_seqscan;
-- claim: 소유권은 lease_until과 version으로만 표시한다(C4). dispatch_state는 바꾸지 않는다.
UPDATE simulation SET lease_until = now() + interval '30 seconds', version = version + 1
  WHERE simulation_id = 'S1';
SELECT t_check('lease 보유 중인 작업은 claim 제외', NOT EXISTS (SELECT 1 FROM t_claimable WHERE simulation_id = 'S1'));
UPDATE simulation SET lease_until = now() - interval '1 second' WHERE simulation_id = 'S1';
SELECT t_check('lease 만료 후 재획득 가능', EXISTS (SELECT 1 FROM t_claimable WHERE simulation_id = 'S1'));
-- I03 안전 재시도 대기: PENDING 유지, attempts 증가, 다음 시도 시각 설정
UPDATE simulation SET lease_until = NULL, attempts = attempts + 1, next_attempt_at = now() + interval '4 seconds',
  version = version + 1 WHERE simulation_id = 'S2';
SELECT t_check('재시도 예정 시각 전에는 claim 제외', NOT EXISTS (SELECT 1 FROM t_claimable WHERE simulation_id = 'S2'));
UPDATE simulation SET next_attempt_at = now() - interval '1 second' WHERE simulation_id = 'S2';
SELECT t_check('재시도 예정 시각 도래 후 claim 대상', EXISTS (SELECT 1 FROM t_claimable WHERE simulation_id = 'S2'));
SELECT t_check('재시도 후 attempts=1, PENDING 유지',
  (SELECT attempts = 1 AND dispatch_state = 'PENDING' FROM simulation WHERE simulation_id = 'S2'));

\echo '## 4. dispatch_state (C4)'
SELECT t_expect_violation('PENDING인데 ai_job_id 존재',
  $$UPDATE simulation SET ai_job_id = 'JOB_X' WHERE simulation_id = 'S2'$$, '23514', 'ck_simulation_dispatch_pending_no_job');
SELECT t_expect_violation('POLLING인데 ai_job_id NULL',
  $$UPDATE simulation SET dispatch_state = 'POLLING' WHERE simulation_id = 'S2'$$, '23514', 'ck_simulation_dispatch_polling_has_job');
SELECT t_expect_violation('DONE인데 Public 상태가 진행 중(QUEUED)',
  $$UPDATE simulation SET dispatch_state = 'DONE' WHERE simulation_id = 'S2'$$, '23514', 'ck_simulation_dispatch_done');
SELECT t_expect_violation('Terminal(FAILED)인데 DONE 아님(PENDING)',
  $$UPDATE simulation SET status = 'FAILED', progress = 0, current_step = NULL, failed_step = 'DISPATCH',
      error_jsonb = '{}' WHERE simulation_id = 'S6'$$,
  '23514', 'ck_simulation_dispatch_done');
SELECT t_expect_violation('Terminal(COMPLETED)인데 DONE 아님(PENDING)',
  $$UPDATE simulation SET status = 'COMPLETED', progress = 100, current_step = NULL WHERE simulation_id = 'S6'$$,
  '23514', 'ck_simulation_dispatch_done');
SELECT t_expect_violation('정의 외 dispatch_state (IN_PROGRESS는 C4에서 제거)',
  $$UPDATE simulation SET dispatch_state = 'IN_PROGRESS' WHERE simulation_id = 'S6'$$, '23514', 'ck_simulation_dispatch_state');
SELECT t_expect_violation('정의 외 dispatch_state (LEASED)',
  $$UPDATE simulation SET dispatch_state = 'LEASED' WHERE simulation_id = 'S6'$$, '23514', 'ck_simulation_dispatch_state');

\echo '## 5. 상태 전이'
SELECT t_expect_ok('QUEUED → RUNNING(PREDICT), I03 수락: ai_job_id 저장 + PENDING → POLLING',
  $$UPDATE simulation SET status = 'RUNNING', progress = 40, current_step = 'PREDICT', ai_job_id = 'JOB_1',
      dispatch_state = 'POLLING', version = version + 1
    WHERE simulation_id = 'S1'$$);
SELECT t_expect_violation('ai_job_id 중복 차단 (POLLING으로 다른 작업에 같은 Job)',
  $$UPDATE simulation SET ai_job_id = 'JOB_1', dispatch_state = 'POLLING' WHERE simulation_id = 'S2'$$,
  '23505', 'uq_simulation_ai_job_id');
SELECT t_expect_ok('RUNNING → RUNNING(SAVE_RESULT, progress 99)',
  $$UPDATE simulation SET progress = 99, current_step = 'SAVE_RESULT' WHERE simulation_id = 'S1'$$);
SELECT t_expect_violation('RUNNING인데 progress 100',
  $$UPDATE simulation SET progress = 100 WHERE simulation_id = 'S1'$$, '23514', 'ck_simulation_progress_completion');
SELECT t_expect_violation('정의 외 current_step',
  $$UPDATE simulation SET current_step = 'SAVING' WHERE simulation_id = 'S1'$$, '23514', 'ck_simulation_current_step');
BEGIN;
INSERT INTO simulation_result (simulation_id, public_result_jsonb, ai_result_jsonb, saved_at) VALUES ('S1', '{}', '{}', now());
UPDATE simulation SET status = 'COMPLETED', progress = 100, current_step = NULL, error_jsonb = NULL, dispatch_state = 'DONE',
  lease_until = NULL, version = version + 1 WHERE simulation_id = 'S1';
COMMIT;
SELECT t_check('RUNNING → COMPLETED + DONE (결과 INSERT와 한 트랜잭션 커밋)',
  (SELECT status = 'COMPLETED' AND progress = 100 AND dispatch_state = 'DONE' AND failed_step IS NULL
     FROM simulation WHERE simulation_id = 'S1')
  AND EXISTS (SELECT 1 FROM simulation_result WHERE simulation_id = 'S1'));
BEGIN;
INSERT INTO simulation_result (simulation_id, public_result_jsonb, ai_result_jsonb, saved_at) VALUES ('S2', '{}', '{}', now());
UPDATE simulation SET status = 'FALLBACK', progress = 100, current_step = NULL, dispatch_state = 'DONE', version = version + 1
  WHERE simulation_id = 'S2';
COMMIT;
SELECT t_check('QUEUED → FALLBACK + DONE (결과와 한 트랜잭션 커밋)',
  (SELECT status = 'FALLBACK' AND dispatch_state = 'DONE' FROM simulation WHERE simulation_id = 'S2')
  AND EXISTS (SELECT 1 FROM simulation_result WHERE simulation_id = 'S2'));
SELECT t_expect_ok('C2: QUEUED → FAILED + DONE (error·failed_step=PREDICT 보존, progress 유지)',
  $$UPDATE simulation SET status = 'FAILED', progress = 40, current_step = NULL, failed_step = 'PREDICT', dispatch_state = 'DONE',
    error_jsonb = '{"code":"AI_TIMEOUT","message":"m","field":null,"details":{},"request_id":"REQ_TEST"}'
    WHERE simulation_id = 'S3'$$);
SELECT t_check('FAILED 행: progress 40, current_step NULL, failed_step PREDICT, DONE',
  (SELECT progress = 40 AND current_step IS NULL AND failed_step = 'PREDICT' AND dispatch_state = 'DONE'
     FROM simulation WHERE simulation_id = 'S3'));
SELECT t_expect_ok('RUNNING(POLLING) → UNSUPPORTED + DONE (error 포함, failed_step NULL)',
  $$UPDATE simulation SET status = 'RUNNING', progress = 40, current_step = 'PREDICT', ai_job_id = 'JOB_4',
      dispatch_state = 'POLLING' WHERE simulation_id = 'S4';
    UPDATE simulation SET status = 'UNSUPPORTED', current_step = NULL, dispatch_state = 'DONE',
      error_jsonb = '{"code":"UNSUPPORTED_TARGET_WEEK"}' WHERE simulation_id = 'S4'$$);
SELECT t_expect_ok('QUEUED → UNSUPPORTED + DONE (error 없음·failed_step 지정: 계약 미정이라 현재 SQL은 허용)',
  $$UPDATE simulation SET status = 'UNSUPPORTED', current_step = NULL, failed_step = 'DISPATCH', dispatch_state = 'DONE'
    WHERE simulation_id = 'S5'$$);
SELECT t_check('terminal 작업은 next_attempt_at가 지나도 claim 제외 (S6만 남음)',
  (SELECT array_agg(simulation_id) FROM t_claimable) = ARRAY['S6']::varchar[]);
-- 아래 위반 시험은 S6(QUEUED, PENDING)을 대상으로 하며, 의도한 CHECK 외에는 정상값을 쓴다.
SELECT t_expect_violation('COMPLETED인데 progress 99',
  $$UPDATE simulation SET status = 'COMPLETED', progress = 99, current_step = NULL, dispatch_state = 'DONE'
    WHERE simulation_id = 'S6'$$,
  '23514', 'ck_simulation_progress_completion');
SELECT t_expect_violation('terminal인데 current_step 존재',
  $$UPDATE simulation SET status = 'FAILED', progress = 40, current_step = 'PREDICT', failed_step = 'PREDICT',
      error_jsonb = '{}', dispatch_state = 'DONE' WHERE simulation_id = 'S6'$$,
  '23514', 'ck_simulation_terminal_step');
SELECT t_expect_violation('FAILED인데 error 없음',
  $$UPDATE simulation SET status = 'FAILED', progress = 40, current_step = NULL, failed_step = 'PREDICT',
      dispatch_state = 'DONE' WHERE simulation_id = 'S6'$$,
  '23514', 'ck_simulation_failed_has_error');
SELECT t_expect_violation('COMPLETED인데 error 존재',
  $$UPDATE simulation SET status = 'COMPLETED', progress = 100, current_step = NULL, error_jsonb = '{}',
      dispatch_state = 'DONE' WHERE simulation_id = 'S6'$$,
  '23514', 'ck_simulation_completed_no_error');
SELECT t_expect_violation('정의 외 상태 CANCELLED',
  $$UPDATE simulation SET status = 'CANCELLED', current_step = NULL WHERE simulation_id = 'S6'$$,
  '23514', 'ck_simulation_status');
SELECT t_expect_violation('progress 101',
  $$UPDATE simulation SET progress = 101 WHERE simulation_id = 'S6'$$, '23514', 'ck_simulation_progress_range');

\echo '## 6. failed_step (C2)'
SELECT t_expect_violation('FAILED인데 failed_step NULL',
  $$UPDATE simulation SET status = 'FAILED', progress = 40, current_step = NULL, error_jsonb = '{}',
      dispatch_state = 'DONE' WHERE simulation_id = 'S6'$$,
  '23514', 'ck_simulation_failed_step_required');
SELECT t_expect_violation('정의 외 failed_step',
  $$UPDATE simulation SET status = 'FAILED', progress = 40, current_step = NULL, failed_step = 'SAVING',
      error_jsonb = '{}', dispatch_state = 'DONE' WHERE simulation_id = 'S6'$$,
  '23514', 'ck_simulation_failed_step');
SELECT t_expect_violation('진행 중(QUEUED)인데 failed_step 존재',
  $$UPDATE simulation SET failed_step = 'DISPATCH' WHERE simulation_id = 'S6'$$,
  '23514', 'ck_simulation_failed_step_forbidden');
SELECT t_expect_violation('진행 중(RUNNING)인데 failed_step 존재',
  $$UPDATE simulation SET status = 'RUNNING', progress = 10, current_step = 'DISPATCH', failed_step = 'DISPATCH'
    WHERE simulation_id = 'S6'$$,
  '23514', 'ck_simulation_failed_step_forbidden');
SELECT t_expect_violation('완료 계열(COMPLETED)인데 failed_step 존재',
  $$UPDATE simulation SET status = 'COMPLETED', progress = 100, current_step = NULL, failed_step = 'PREDICT',
      dispatch_state = 'DONE' WHERE simulation_id = 'S6'$$,
  '23514', 'ck_simulation_failed_step_forbidden');
SELECT t_check('UNSUPPORTED는 failed_step NULL(S4)·값(S5) 모두 현재 SQL에서 허용 (계약 미정)',
  (SELECT failed_step IS NULL FROM simulation WHERE simulation_id = 'S4')
  AND (SELECT failed_step = 'DISPATCH' FROM simulation WHERE simulation_id = 'S5'));

\echo '## 7. terminal 보호 / 낙관적 잠금'
WITH u AS (
  UPDATE simulation SET status = 'COMPLETED', progress = 100, failed_step = NULL, error_jsonb = NULL, version = version + 1
  WHERE simulation_id = 'S3' AND status IN ('QUEUED', 'RUNNING') RETURNING 1)
SELECT t_check('FAILED 작업에 늦은 worker의 완료 갱신 0건', count(*) = 0) FROM u;
SELECT t_expect_violation('DONE 이후 늦은 worker가 POLLING으로 되돌림 거절',
  $$UPDATE simulation SET dispatch_state = 'POLLING', ai_job_id = 'JOB_3' WHERE simulation_id = 'S3'$$,
  '23514', 'ck_simulation_dispatch_done');
SELECT version AS v_s6 FROM simulation WHERE simulation_id = 'S6' \gset
UPDATE simulation SET lease_until = now() + interval '30 seconds', version = version + 1 WHERE simulation_id = 'S6';
WITH u AS (
  UPDATE simulation SET status = 'RUNNING', progress = 10, current_step = 'DISPATCH', version = version + 1
  WHERE simulation_id = 'S6' AND version = :v_s6 AND status IN ('QUEUED', 'RUNNING') RETURNING 1)
SELECT t_check('오래된 version으로 갱신 시 0건 (낙관적 잠금)', count(*) = 0) FROM u;
UPDATE simulation SET lease_until = NULL, status = 'RUNNING', progress = 99, current_step = 'SAVE_RESULT',
  ai_job_id = 'JOB_6', dispatch_state = 'POLLING', version = version + 1
  WHERE simulation_id = 'S6';

\echo '## 8. 결과 저장 원자성 / 중복'
SELECT t_expect_violation('결과 INSERT 실패 시 같은 트랜잭션의 COMPLETED·DONE 갱신도 실패',
  $$UPDATE simulation SET status = 'COMPLETED', progress = 100, current_step = NULL, dispatch_state = 'DONE',
      version = version + 1 WHERE simulation_id = 'S6';
    INSERT INTO simulation_result (simulation_id, public_result_jsonb, ai_result_jsonb, saved_at) VALUES ('S6', '{}', '"bad"', now())$$,
  '23514', 'ck_simulation_result_ai_type');
SELECT t_check('결과 저장 실패 후 상태는 RUNNING·progress 99·POLLING 유지, 결과 없음',
  (SELECT status = 'RUNNING' AND progress = 99 AND current_step = 'SAVE_RESULT' AND dispatch_state = 'POLLING'
     FROM simulation WHERE simulation_id = 'S6')
  AND NOT EXISTS (SELECT 1 FROM simulation_result WHERE simulation_id = 'S6'));
SELECT t_expect_violation('결과 중복 저장 차단',
  $$INSERT INTO simulation_result (simulation_id, public_result_jsonb, ai_result_jsonb, saved_at) VALUES ('S1', '{}', '{}', now())$$,
  '23505', 'pk_simulation_result');
SELECT t_expect_violation('없는 simulation의 결과 차단 (FK)',
  $$INSERT INTO simulation_result (simulation_id, public_result_jsonb, ai_result_jsonb, saved_at) VALUES ('S_NONE', '{}', '{}', now())$$,
  '23503', 'fk_simulation_result_simulation');
SELECT t_expect_violation('결과가 있는 simulation 삭제 차단',
  $$DELETE FROM simulation WHERE simulation_id = 'S1'$$, '23503', 'fk_simulation_result_simulation');
SELECT t_expect_violation('public_result_jsonb 비객체 차단',
  $$INSERT INTO simulation_result (simulation_id, public_result_jsonb, ai_result_jsonb, saved_at) VALUES ('S6', '"bad"', '{}', now())$$,
  '23514', 'ck_simulation_result_public_type');
