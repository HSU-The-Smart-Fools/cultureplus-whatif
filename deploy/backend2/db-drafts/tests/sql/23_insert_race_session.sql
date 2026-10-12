-- 세션 B: 세션 A가 커밋하기 전에 같은 key로 접수. A 커밋까지 대기한 뒤 UNIQUE 위반이어야 한다.
SELECT t_expect_violation('동시 접수: 같은 Idempotency-Key 두 번째 세션은 23505로 거절',
  t_accept_sql('RACE_B', 'CP4', 'race_key_0001'), '23505', 'uq_simulation_idempotency_key');
