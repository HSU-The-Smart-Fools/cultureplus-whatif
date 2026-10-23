-- 두 번째 완료 worker(TD_R): 같은 결과를 다시 저장하려 한다.
-- 첫 완료 트랜잭션의 INSERT가 커밋될 때까지 PK 인덱스에서 기다린 뒤 23505로 거절되어야 한다(결과 덮어쓰기 방지).
SET lock_timeout = '30s';
SELECT t_expect_violation('결과 동시 저장: 두 번째 worker의 결과 INSERT는 PK로 거절',
    $$INSERT INTO simulation_result (simulation_id, public_result_jsonb, ai_result_jsonb, saved_at)
      VALUES ('TD_R', '{"by":"second"}', '{}', now())$$,
    '23505', 'pk_simulation_result');
