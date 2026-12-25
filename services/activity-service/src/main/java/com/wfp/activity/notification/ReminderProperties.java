package com.wfp.activity.notification;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings of the reminders (UC-ACTIVITY-006). When the job runs is set with {@code activity.reminders.interval} and
 * {@code activity.reminders.initial-delay}.
 *
 * @param quarantineDecisionDelay time from the lot's creation to the reminder (BR-1)
 * @param batchSize               how many due reminders are read at a time
 */
@ConfigurationProperties("activity.reminders")
record ReminderProperties(@DefaultValue("P14D") Duration quarantineDecisionDelay,
                          @DefaultValue("100") int batchSize) {

    ReminderProperties {
        if (!quarantineDecisionDelay.isPositive() || batchSize < 1) {
            throw new IllegalArgumentException("activity.reminders: delay and batch size must be positive");
        }
    }
}
