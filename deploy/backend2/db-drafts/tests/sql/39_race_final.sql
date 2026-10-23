-- 경쟁 시험 후 최종 DB 상태 (t_race, 단일 세션). 러너가 모든 경쟁 세션을 끝낸 뒤 실행한다.

\echo '## 12. 경쟁 후 최종 상태'
SELECT t_check('A lease: RL1 version 2(B 소유), QUEUED·progress 0 유지(A의 늦은 갱신 없음), lease 유효',
  (SELECT version = 2 AND status = 'QUEUED' AND progress = 0 AND lease_until > now() AND dispatch_state = 'PENDING'
     FROM simulation WHERE simulation_id = 'RL1'));
SELECT t_check('A lease: B의 lease가 유효한 동안 RL1은 claim 대상 아님',
  NOT EXISTS (SELECT 1 FROM t_claimable WHERE simulation_id = 'RL1'));
SELECT t_check('B version(커밋): OV1 version 8, progress 40(먼저 커밋한 X의 값)',
  (SELECT version = 8 AND progress = 40 FROM simulation WHERE simulation_id = 'OV1'));
SELECT t_check('B version(롤백): OV2 version 8, progress 55(X 롤백 후 Y의 값)',
  (SELECT version = 8 AND progress = 55 FROM simulation WHERE simulation_id = 'OV2'));
SELECT t_check('C 봉인: PD_R SEALED, 먼저 온 요청의 Scenario, 원문·후보·사전 버전 보존',
  (SELECT state = 'SEALED' AND scenario_jsonb = '{"by":"seal_p"}'::jsonb AND sealed_at IS NOT NULL
      AND structure_input_jsonb = '{"program_name":"race"}'::jsonb AND attributes_jsonb = '[{"attribute_id":"A1"}]'::jsonb
      AND dictionary_version = 'dict_v1'
     FROM plan WHERE plan_id = 'PD_R'));
SELECT t_check('C 봉인: PD_R의 Simulation은 먼저 온 요청 1건뿐',
  (SELECT string_agg(simulation_id || ':' || idempotency_key, ',') FROM simulation WHERE plan_id = 'PD_R') = 'SIM_P:seal_key_P001');
WITH u AS (UPDATE plan SET state = 'SEALED', scenario_jsonb = '{"by":"again"}', sealed_at = now()
           WHERE plan_id = 'PD_R' AND state = 'DRAFT' RETURNING 1)
SELECT t_check('C 봉인: 이미 SEALED인 Plan 재봉인(조건부) 0건', count(*) = 0) FROM u;
SELECT t_check('D 완료 경쟁: TD_R COMPLETED·100·DONE·version 6, error·failed_step 없음, 결과 1건은 완료 worker의 것',
  (SELECT status = 'COMPLETED' AND progress = 100 AND dispatch_state = 'DONE' AND version = 6
      AND error_jsonb IS NULL AND failed_step IS NULL AND current_step IS NULL
     FROM simulation WHERE simulation_id = 'TD_R')
  AND (SELECT count(*) FROM simulation_result WHERE simulation_id = 'TD_R') = 1
  AND (SELECT public_result_jsonb = '{"by":"finish"}'::jsonb FROM simulation_result WHERE simulation_id = 'TD_R'));
