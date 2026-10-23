-- 테스트 전용 헬퍼. 일회용 테스트 DB에만 설치한다(초안 마이그레이션의 일부가 아님).
-- 모든 판정 함수는 'PASS | 라벨 | 상세' 또는 'FAIL | 라벨 | 상세' 한 줄을 반환한다.

-- 정상 실행을 기대한다. 오류가 나면 FAIL.
CREATE FUNCTION t_expect_ok(label text, stmt text) RETURNS text AS $$
DECLARE
    st  text;
    msg text;
BEGIN
    EXECUTE stmt;
    RETURN 'PASS | ' || label || ' | ok';
EXCEPTION WHEN OTHERS THEN
    GET STACKED DIAGNOSTICS st = RETURNED_SQLSTATE, msg = MESSAGE_TEXT;
    RETURN 'FAIL | ' || label || ' | unexpected error ' || st || ': ' || msg;
END $$ LANGUAGE plpgsql;

-- 특정 SQLSTATE와 제약(또는 NOT NULL 컬럼) 위반을 기대한다.
-- 제약·컬럼 이름이 없는 오류(예: 22001 길이 초과)는 want_target에 '-'를 준다.
-- 다른 오류나 다른 제약 위반, 또는 성공은 모두 FAIL. 변경 내용은 항상 롤백된다.
CREATE FUNCTION t_expect_violation(label text, stmt text, want_state text, want_target text) RETURNS text AS $$
DECLARE
    st  text;
    msg text;
    con text;
    col text;
    target text;
BEGIN
    BEGIN
        EXECUTE stmt;
        RAISE EXCEPTION '__t_unexpected_success__';
    EXCEPTION WHEN OTHERS THEN
        GET STACKED DIAGNOSTICS st = RETURNED_SQLSTATE, msg = MESSAGE_TEXT,
                                con = CONSTRAINT_NAME, col = COLUMN_NAME;
        IF msg = '__t_unexpected_success__' THEN
            RETURN 'FAIL | ' || label || ' | statement succeeded, expected ' || want_state || ' ' || want_target;
        END IF;
        target := coalesce(nullif(con, ''), nullif(col, ''), '-');
        IF st = want_state AND target = want_target THEN
            RETURN 'PASS | ' || label || ' | ' || st || ' ' || target;
        END IF;
        RETURN 'FAIL | ' || label || ' | expected ' || want_state || ' ' || want_target
               || ', got ' || st || ' ' || target || ': ' || msg;
    END;
END $$ LANGUAGE plpgsql;

CREATE FUNCTION t_check(label text, cond boolean) RETURNS text AS $$
    SELECT CASE WHEN coalesce(cond, false) THEN 'PASS | ' || label || ' | ok'
                ELSE 'FAIL | ' || label || ' | condition was ' || coalesce(cond::text, 'null') END
$$ LANGUAGE sql;

-- 실행계획에 특정 인덱스가 쓰이는지 확인
CREATE FUNCTION t_plan_uses(query text, index_name text) RETURNS boolean AS $$
DECLARE
    line text;
BEGIN
    FOR line IN EXECUTE 'EXPLAIN (COSTS OFF) ' || query LOOP
        IF position(index_name IN line) > 0 THEN
            RETURN true;
        END IF;
    END LOOP;
    RETURN false;
END $$ LANGUAGE plpgsql;

-- 시험 데이터 SQL 생성기
-- P06을 P04 없이 실행한 SEALED Plan: 원문·사전 버전 NULL, attributes_jsonb는 생략(DEFAULT [])
CREATE FUNCTION t_sealed_plan_sql(pid text) RETURNS text AS $$
    SELECT format($f$INSERT INTO plan (plan_id, version, state, scenario_jsonb, created_at, sealed_at)
                     VALUES (%L, 1, 'SEALED', '{}', now(), now())$f$, pid)
$$ LANGUAGE sql;

-- P06 접수 형태: next_attempt_at 생략(DEFAULT), QUEUED/DISPATCH, dispatch_state PENDING, ai_job_id 없음.
-- fallback이 NULL이면 fallback_model_versions_jsonb 컬럼을 생략한다(DEFAULT [] 확인용).
CREATE FUNCTION t_accept_sql(sid text, pid text, ikey text, fallback jsonb DEFAULT '[]') RETURNS text AS $$
    SELECT format($f$INSERT INTO simulation (simulation_id, plan_id, idempotency_key, public_request_hash, request_id,
        normalized_request_jsonb, facility_snapshot_jsonb, accepted_response_jsonb, ai_request_jsonb%s,
        data_mode, forecast_origin, data_snapshot_id, model_version, status, progress, current_step,
        created_at, updated_at, deadline_at, dispatch_state)
        VALUES (%L, %L, %L, 'hash', 'REQ_TEST', '{}', '{}', '{}', '{}'%s,
        'MOCK', '2026-10-14', 'mock_20261014_v1', 'mock_fixture_1.3', 'QUEUED', 0, 'DISPATCH',
        now(), now(), now() + interval '180 seconds', 'PENDING')$f$,
        CASE WHEN fallback IS NULL THEN '' ELSE ', fallback_model_versions_jsonb' END,
        sid, pid, ikey,
        CASE WHEN fallback IS NULL THEN '' ELSE ', ' || quote_literal(fallback::text) END)
$$ LANGUAGE sql;

-- worker claim 조건 (README 구현상 결정과 동일)
CREATE VIEW t_claimable AS
    SELECT simulation_id FROM simulation
    WHERE status IN ('QUEUED', 'RUNNING')
      AND next_attempt_at <= now()
      AND (lease_until IS NULL OR lease_until < now());
