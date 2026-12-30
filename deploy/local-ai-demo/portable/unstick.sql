-- 시연 DB: 이미 실패로 끝난 시뮬레이션인데 내부 표시가 'AI에 보냄/응답 불확실'로 남아 다음 요청을 모두 막는 경우만 '처리 끝남(실패)'으로 정리 (2026-11-29)
update simulation set ai_request_jsonb = jsonb_set(ai_request_jsonb, '{_sync,state}', '"RESOLVED_FAILURE"')
 where status = 'FAILED' and ai_request_jsonb->'_sync'->>'state' in ('SENT','UNCERTAIN');
