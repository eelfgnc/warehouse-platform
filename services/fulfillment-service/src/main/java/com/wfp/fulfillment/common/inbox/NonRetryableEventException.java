package com.wfp.fulfillment.common.inbox;

/**
 * Thrown by a consumer for a message that can never be processed (unparsable envelope, unknown enum value,
 * impossible state; TL-9). The error handler sends it straight to the dead-letter topic without retries.
 * Transient errors (database or broker unavailable) must be thrown as they are: they are retried 3 times.
 */
public class NonRetryableEventException extends RuntimeException {

    public NonRetryableEventException(String message) {
        super(message);
    }

    public NonRetryableEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
