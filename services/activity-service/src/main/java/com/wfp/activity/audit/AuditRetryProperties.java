package com.wfp.activity.audit;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Back-off between the attempts to store an audit entry while the database is unavailable. It doubles from
 * {@code initialInterval} up to {@code maxInterval}, without a limit on the number of attempts.
 *
 * @param initialInterval default 1 s
 * @param maxInterval     default 30 s; at most 60 s, because the consumer does not poll while it waits and must
 *                        stay well inside {@code max.poll.interval.ms} (5 minutes) to keep its partitions
 */
@ConfigurationProperties("activity.audit.database-retry")
public record AuditRetryProperties(Duration initialInterval, Duration maxInterval) {

    private static final Duration LONGEST_INTERVAL = Duration.ofSeconds(60);

    public AuditRetryProperties {
        initialInterval = initialInterval == null ? Duration.ofSeconds(1) : initialInterval;
        maxInterval = maxInterval == null ? Duration.ofSeconds(30) : maxInterval;
        if (!initialInterval.isPositive() || maxInterval.compareTo(initialInterval) < 0
                || maxInterval.compareTo(LONGEST_INTERVAL) > 0) {
            throw new IllegalArgumentException("activity.audit.database-retry needs "
                    + "0 < initial-interval <= max-interval <= " + LONGEST_INTERVAL);
        }
    }
}
