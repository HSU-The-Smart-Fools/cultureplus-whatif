package com.whatif.simulation.worker;

/** claim한 작업 하나를 처리한 결과(로그·테스트용). */
public enum JobOutcome {
    /** I03 접수 성공: ai_job_id 저장, POLLING, 다음 폴링 예약. */
    DISPATCHED,
    /** I04 정상 진행(ACCEPTED/QUEUED/RUNNING): 필요하면 상태 갱신 후 다음 폴링 예약. attempts 그대로. */
    POLLED,
    /** I04 COMPLETED/FALLBACK인데 I05 결과가 아직 없음: RUNNING + SAVE_RESULT로 두고 다음 폴링에서 다시 본다. */
    WAITING_FOR_RESULT,
    /** I05 결과 검증·저장 완료: 결과 행 + COMPLETED(100%)를 한 트랜잭션으로 커밋. */
    COMPLETED,
    /** I05 결과 검증·저장 완료: 결과 행 + FALLBACK(100%)를 한 트랜잭션으로 커밋. */
    FALLBACK,
    /** 결과 저장 트랜잭션이 DB 오류로 롤백됨: 같은 Job 결과를 다시 조회·저장하도록 재시도 예약. */
    RESULT_SAVE_RETRY,
    /** 일시 장애: 재시도 예약(attempts + 1). */
    RETRY_SCHEDULED,
    /** I03 재전송이 허용되지 않아(멱등 미확인) 보내지 않고 deadline까지 기다린다. */
    DISPATCH_DEFERRED,
    /** I04 UNSUPPORTED: deadline 전에 UNSUPPORTED로 종료(결과 행 없음, 폴링 중단). */
    UNSUPPORTED,
    /** 원인 코드와 함께 FAILED로 종료. */
    FAILED,
    /** deadline 초과로 FAILED + AI_TIMEOUT 종료. */
    DEADLINE_FAILED,
    /** version·lease·종료 상태 조건으로 갱신이 0건: 다른 worker가 소유했거나 이미 끝남. 손을 뗀다. */
    OWNERSHIP_LOST,
    /** 예상하지 못한 오류. 상태를 바꾸지 않았고 lease가 끝나면 다시 claim된다. */
    ERROR
}
