package com.whatif.aiclient.api;

import com.whatif.aiclient.dto.AiDtos.JobResult;

/**
 * [인터페이스 5/5] I05 결과 검증 규칙 (CONTRACT.md 6장·6A, 계약 패키지 tests/check_contract.py의 check_prediction이 기준 명세).
 * 규칙 구현은 B1, 호출 시점(결과 저장 직전)과 실패 처리(FAILED+AI_RESPONSE_INVALID)는 B2.
 * 상태 없음: DB를 읽지 않고 expected와 result만 본다.
 */
public interface AiResultValidator {
    ResultCheck check(ExpectedRun expected, JobResult result);
}
