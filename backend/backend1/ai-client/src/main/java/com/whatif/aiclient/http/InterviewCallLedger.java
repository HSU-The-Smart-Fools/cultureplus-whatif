package com.whatif.aiclient.http;

import tools.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.Map;

/**
 * A reservation must commit independently BEFORE dispatch. Never retry an uncertain reservation.
 * {@code finish} may release a reservation only when the audit says {@code dispatch=NOT_SENT} (the request body was
 * provably never handed to the HTTP client). The attempt row stays, so the same job is never dispatched again.
 */
public interface InterviewCallLedger {
    enum Decision { SEND, CACHED, ALREADY_SENT, CONFLICT, BUDGET_LIMIT, BUSY }
    record Claim(Decision decision,long ordinal,JsonNode result) {}
    Claim reserve(String simulationId,String fingerprint,String model,int people,int maxCalls,
                  BigDecimal maxCostUsd,BigDecimal reserveUsd);
    void finish(String simulationId,String fingerprint,Map<String,Object> audit,JsonNode publicInterview);
}
