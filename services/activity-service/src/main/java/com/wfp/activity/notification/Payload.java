package com.wfp.activity.notification;

import com.wfp.activity.common.inbox.NonRetryableEventException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Checks of required payload fields, used in the compact constructors of the event records: a failure there makes
 * the event non-retryable (UC-ACTIVITY-004 E1, TL-9). Messages name the field, never its value.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class Payload {

    private static final Instant EARLIEST = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59.999Z");

    static <T> T required(T value, String field) {
        if (value == null) {
            throw new NonRetryableEventException("Missing " + field);
        }
        return value;
    }

    static String text(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new NonRetryableEventException("Missing " + field);
        }
        return value;
    }

    /** The time is kept as text in the records so that only an ISO-8601 instant is accepted, not a number. */
    static Instant instant(String value, String field) {
        Instant instant;
        try {
            instant = Instant.parse(text(value, field));
        } catch (DateTimeParseException e) {
            throw new NonRetryableEventException(field + " is not an ISO-8601 instant", e);
        }
        if (instant.isBefore(EARLIEST) || instant.isAfter(LATEST)) {
            throw new NonRetryableEventException(field + " is out of range");
        }
        return instant;
    }
}
