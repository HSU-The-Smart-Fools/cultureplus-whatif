package com.whatif.aiclient.api;

import java.time.Duration;
import java.util.Map;

/** A single synchronous calculation, never an AI Job or an authorization to resend. */
public interface SynchronousAiClient extends InternalAiClient {
    /** Explicit capability of the isolated daily-input runtime; ordinary clients remain strict. */
    default boolean optionalDailyInput(){return false;}
    default boolean interviewConfigured(){return false;}
    Map<String,Object> simulate(ExpectedRun expected, String requestId, Duration budget);
    void validatePrediction(ExpectedRun expected,Map<String,Object> prediction);
    default String outputContract(){return "1.4.0";}
}
