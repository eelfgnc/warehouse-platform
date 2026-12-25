package com.wfp.activity.audit;

import com.wfp.activity.common.error.ApiException;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Query parameter rules that the staff view and the seller view share. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class AuditQueryParameters {

    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    static final int MAX_PAGE = 21_474_836;
    /** The range of the stored {@code occurredAt} values; PostgreSQL cannot compare with every Java instant. */
    private static final Instant EARLIEST = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59.999Z");

    /** An empty value ({@code action=}) is no filter. */
    static String present(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    static Instant inRange(String name, Instant value) {
        if (value != null && (value.isBefore(EARLIEST) || value.isAfter(LATEST))) {
            throw ApiException.invalidParameter(name, "OUT_OF_RANGE", "is out of range");
        }
        return value;
    }
}
