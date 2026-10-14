-- 경쟁 시험용 게이트 세션. advisory lock :gate를 잡고 기다린다.
-- 러너가 이 세션을 pg_terminate_backend로 끝내야 lock이 풀린다(시간에 의존하지 않는 동기화).
-- pg_sleep(120)은 러너가 실패했을 때를 위한 상한일 뿐이다.
SELECT pg_advisory_lock(:gate);
SELECT pg_sleep(120);
