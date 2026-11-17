package com.whatif.aiclient.http;

import com.whatif.aiclient.api.ExpectedRun;
import tools.jackson.databind.JsonNode;
import java.time.Duration;

/** Optional interview failure must never invalidate the core Python forecast. */
public interface InterviewGateway {
    boolean configured();
    JsonNode obtain(ExpectedRun expected, Duration remaining);
}
