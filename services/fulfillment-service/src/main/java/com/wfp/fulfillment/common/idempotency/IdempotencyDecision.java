package com.wfp.fulfillment.common.idempotency;

/** Result of claiming an {@code Idempotency-Key}: run the operation, or answer with the stored response. */
public sealed interface IdempotencyDecision {

    /** First request with this key: execute the operation. */
    record Proceed() implements IdempotencyDecision {
    }

    /** Same key and same request were completed before: return this response without executing again. */
    record Replay(int status, String body, String location) implements IdempotencyDecision {
    }
}
