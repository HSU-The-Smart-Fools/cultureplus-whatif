package com.whatif.simulation.domain.simulation;

import java.util.Set;

/**
 * UNSUPPORTED 원인 허용 목록 (CONTRACT 5장 UNSUPPORTED·FAILED 종료 항목, 8장 공통 오류 코드 표 머리말, O-02, 1.3.1).
 *
 * <p>의미에 "UNSUPPORTED 원인"이 있는 422 코드 4개뿐이다. 다른 422 코드(INVALID_SCENARIO·UNCONFIRMED_ATTRIBUTES는 접수 전
 * 검증 코드)는 원인이 아니다. 원인이 없거나 이 목록 밖이면 Public UNSUPPORTED가 아니라 FAILED + AI_RESPONSE_INVALID이고,
 * 코드를 바꾸거나 만들어 넣지 않는다(UNSUPPORTED_FACILITY 등으로 대체 금지).
 */
public final class UnsupportedCause {

    /** 허용 원인 코드(대소문자 보정 없이 정확히 같을 때만). */
    public static final Set<String> ALLOWED = Set.of(
            "UNSUPPORTED_FACILITY", "OUT_OF_SUPPORTED_RANGE", "UNSUPPORTED_MOCK_SCENARIO", "UNSUPPORTED_TARGET_WEEK");

    /** AI가 실패 단계를 주지 않았을 때의 failed_step (CONTRACT 5장, O-02 확정). */
    public static final SimulationStep DEFAULT_FAILED_STEP = SimulationStep.PREDICT;

    private UnsupportedCause() {
    }

    public static boolean isAllowed(Object code) {
        return code instanceof String s && ALLOWED.contains(s);
    }
}
