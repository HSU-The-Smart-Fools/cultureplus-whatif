-- 경쟁 시험 데이터 (별도 테스트 DB t_race). 시작 상태의 version을 고정해 둔다.
-- RL1: lease 재획득(A)        OV1·OV2: 낙관적 잠금 경쟁(B)       PD_R: DRAFT 동시 봉인(C)
-- TD_C/TD_F/TD_U/TD_X: 종료 상태 보호(D)       TD_R: 완료 처리와 늦은 worker·두 번째 결과 저장 경쟁(D)
SELECT t_sealed_plan_sql(p) FROM unnest(ARRAY['RP_RL1', 'RP_OV1', 'RP_OV2', 'RP_TDC', 'RP_TDF', 'RP_TDU', 'RP_TDX', 'RP_TDR']) AS p \gexec

INSERT INTO plan (plan_id, version, state, structure_input_jsonb, attributes_jsonb, dictionary_version, created_at)
VALUES ('PD_R', 1, 'DRAFT', '{"program_name":"race"}', '[{"attribute_id":"A1"}]', 'dict_v1', now());

SELECT t_accept_sql(s, p, k) FROM (VALUES
    ('RL1',  'RP_RL1', 'rkey_RL1_0001'),
    ('OV1',  'RP_OV1', 'rkey_OV1_0001'),
    ('OV2',  'RP_OV2', 'rkey_OV2_0001'),
    ('TD_C', 'RP_TDC', 'rkey_TDC_0001'),
    ('TD_F', 'RP_TDF', 'rkey_TDF_0001'),
    ('TD_U', 'RP_TDU', 'rkey_TDU_0001'),
    ('TD_X', 'RP_TDX', 'rkey_TDX_0001'),
    ('TD_R', 'RP_TDR', 'rkey_TDR_0001')) AS v(s, p, k) \gexec

UPDATE simulation SET version = 7 WHERE simulation_id IN ('OV1', 'OV2');

UPDATE simulation SET status = 'COMPLETED', progress = 100, current_step = NULL, ai_job_id = 'JOB_TDC',
    dispatch_state = 'DONE', version = 3 WHERE simulation_id = 'TD_C';
UPDATE simulation SET status = 'FALLBACK', progress = 100, current_step = NULL, ai_job_id = 'JOB_TDF',
    dispatch_state = 'DONE', version = 3 WHERE simulation_id = 'TD_F';
UPDATE simulation SET status = 'UNSUPPORTED', progress = 40, current_step = NULL, ai_job_id = 'JOB_TDU',
    dispatch_state = 'DONE', error_jsonb = '{"code":"UNSUPPORTED_TARGET_WEEK"}', version = 3 WHERE simulation_id = 'TD_U';
UPDATE simulation SET status = 'FAILED', progress = 40, current_step = NULL, failed_step = 'PREDICT',
    dispatch_state = 'DONE', error_jsonb = '{"code":"AI_TIMEOUT"}', version = 3 WHERE simulation_id = 'TD_X';
UPDATE simulation SET status = 'RUNNING', progress = 99, current_step = 'SAVE_RESULT', ai_job_id = 'JOB_TDR',
    dispatch_state = 'POLLING', version = 5 WHERE simulation_id = 'TD_R';

INSERT INTO simulation_result (simulation_id, public_result_jsonb, ai_result_jsonb, saved_at) VALUES
    ('TD_C', '{"by":"orig"}', '{}', now()),
    ('TD_F', '{"by":"orig"}', '{}', now());
