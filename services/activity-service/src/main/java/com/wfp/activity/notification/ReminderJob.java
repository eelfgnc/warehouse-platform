package com.wfp.activity.notification;

import com.wfp.activity.common.util.Ids;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends the due reminders (UC-ACTIVITY-006 step 3), also those that became due while the service was down (A3). Each
 * reminder has its own transaction, which locks it, stores the notification and sets it {@code SENT}: several
 * instances send it once, and a failing one stays {@code PENDING} for the next run without holding up the others (E2).
 *
 * <p>The first run waits after the start, so that the consumer can first cancel the reminders of decisions that
 * arrived while the service was down.
 */
@Component
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ReminderJob {

    /** Before every possible due time. */
    private static final ReminderRepository.Due START =
            new ReminderRepository.Due(new UUID(0, 0), Instant.parse("0001-01-01T00:00:00Z"));

    private final ReminderRepository reminders;
    private final NotificationRepository notifications;
    private final NotificationTexts texts;
    private final ReminderProperties properties;
    private final TransactionTemplate transaction;
    private final Clock clock;

    @Scheduled(fixedDelayString = "${activity.reminders.interval:PT1M}",
            initialDelayString = "${activity.reminders.initial-delay:PT5M}")
    void sendDue() {
        Instant now = clock.instant();
        int sent = 0;
        int failed = 0;
        List<ReminderRepository.Due> due = reminders.findDue(now, START, properties.batchSize());
        while (!due.isEmpty()) {
            for (ReminderRepository.Due reminder : due) {
                try {
                    if (Boolean.TRUE.equals(transaction.execute(status -> send(reminder.id(), now)))) {
                        sent++;
                    }
                } catch (RuntimeException e) {
                    failed++;
                    log.error("Reminder {} could not be sent, it stays pending", reminder.id(), e);
                }
            }
            due = reminders.findDue(now, due.getLast(), properties.batchSize());
        }
        if (sent > 0 || failed > 0) {
            log.info("Reminders: {} sent, {} failed", sent, failed);
        }
    }

    private boolean send(UUID reminderId, Instant now) {
        return reminders.lockPending(reminderId).map(reminder -> {
            var draft = new NotificationDraft(NotificationType.QUARANTINE_DECISION_REMINDER,
                    Audience.seller(reminder.sellerId()), reminder.lotId(), reminder.dueAt(), reminder.values());
            UUID notificationId = Ids.newId();
            notifications.insertIfAbsent(notificationId, "REMINDER:" + reminder.id(), draft, texts.title(draft),
                    texts.body(draft), null, null, now);
            reminders.markSent(reminder.id(), notificationId, now);
            return true;
        }).orElse(false);
    }
}
