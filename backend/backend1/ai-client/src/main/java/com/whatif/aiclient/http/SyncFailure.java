package com.whatif.aiclient.http;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.common.error.ApiErrorCode;

/** Uncertain means the endpoint must remain fenced; retryable is always false. */
public final class SyncFailure extends AiClientException {
    private final boolean uncertain;
    public SyncFailure(ApiErrorCode code, boolean uncertain) {
        super(code,null,false,"Python synchronous prediction failed",null);
        this.uncertain=uncertain;
    }
    public boolean uncertain(){return uncertain;}
}
