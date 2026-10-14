package com.whatif.aiclient.api;

import java.util.List;

/** violations가 비어 있으면 통과. 하나라도 있으면 B2는 FAILED + AI_RESPONSE_INVALID (값을 고쳐 저장하지 않는다). */
public record ResultCheck(List<String> violations) {
    public boolean ok() { return violations.isEmpty(); }
}
