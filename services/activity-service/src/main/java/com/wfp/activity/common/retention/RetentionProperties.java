package com.wfp.activity.common.retention;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How long rows are kept (UC-ACTIVITY-008 BR-1 to BR-3, BR-5). There is deliberately no setting for audit entries:
 * they are kept indefinitely (ADR-0015). The time of the daily run is {@code activity.retention.cron}.
 *
 * @param notification     age of a notification, with its read marks, counted from its creation
 * @param finishedReminder time since a reminder was sent or cancelled
 * @param inbox            age of an inbox row (ADR-0018 6.2)
 * @param batchSize        rows per delete statement, each its own transaction
 */
@ConfigurationProperties("activity.retention")
public record RetentionProperties(@DefaultValue("P90D") Duration notification,
                                  @DefaultValue("P90D") Duration finishedReminder,
                                  @DefaultValue("P30D") Duration inbox,
                                  @DefaultValue("1000") int batchSize) {

    public RetentionProperties {
        // A wrong sign or unit would delete rows that must be kept: refuse to start.
        for (Duration period : new Duration[] {notification, finishedReminder, inbox}) {
            if (period.compareTo(Duration.ofDays(1)) < 0) {
                throw new IllegalArgumentException("activity.retention: a period is at least one day");
            }
        }
        if (batchSize < 1) {
            throw new IllegalArgumentException("activity.retention: the batch size must be positive");
        }
    }
}
