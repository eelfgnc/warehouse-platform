package com.wfp.inventory.common.web;

import com.wfp.inventory.common.error.ApiException;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Time filters of the lists ({@code createdFrom}, {@code createdTo}). */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class InstantFilter {

    // what PostgreSQL and the four-digit ISO-8601 years both can hold
    private static final Instant EARLIEST = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59Z");

    /** @throws ApiException {@code 400 VALIDATION_FAILED}; {@code null} means not filtered and passes */
    public static void requireInRange(String name, Instant value) {
        if (value != null && (value.isBefore(EARLIEST) || value.isAfter(LATEST))) {
            throw ApiException.invalidParameter(name, "INVALID_FORMAT", "has an invalid format");
        }
    }
}
