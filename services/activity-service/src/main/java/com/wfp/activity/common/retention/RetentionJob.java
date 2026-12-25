package com.wfp.activity.common.retention;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The daily purge (UC-ACTIVITY-008): notifications with their read marks (by cascade), finished reminders and inbox
 * rows. A pending reminder is never removed, and {@code audit_entry} is not touched (BR-4).
 *
 * <p>There is no surrounding transaction: each batch commits on its own, so locks are short and a failure keeps what
 * is done. Rows that another instance holds are skipped, so several instances do not wait for each other (A1).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class RetentionJob {

    private static final String NOTIFICATIONS = """
            DELETE FROM notification WHERE id IN (
                SELECT id FROM notification WHERE created_at < :before
                LIMIT :batch FOR UPDATE SKIP LOCKED)""";
    private static final String REMINDERS = """
            DELETE FROM scheduled_reminder WHERE id IN (
                SELECT id FROM scheduled_reminder WHERE status <> 'PENDING' AND updated_at < :before
                LIMIT :batch FOR UPDATE SKIP LOCKED)""";
    private static final String INBOX = """
            DELETE FROM processed_event WHERE event_id IN (
                SELECT event_id FROM processed_event WHERE processed_at < :before
                LIMIT :batch FOR UPDATE SKIP LOCKED)""";

    private final JdbcClient jdbc;
    private final Clock clock;
    private final RetentionProperties properties;

    @Scheduled(cron = "${activity.retention.cron:0 15 3 * * *}")
    public void purge() {
        Instant now = clock.instant();
        purge("notification", NOTIFICATIONS, now, properties.notification());
        purge("scheduled_reminder", REMINDERS, now, properties.finishedReminder());
        purge("processed_event", INBOX, now, properties.inbox());
    }

    /** A failing table does not keep the others from being purged; the next run tries again (E1). */
    private void purge(String table, String sql, Instant now, Duration retention) {
        long removed = 0;
        try {
            int batch;
            do {
                batch = jdbc.sql(sql)
                        .param("before", now.minus(retention).atOffset(ZoneOffset.UTC))
                        .param("batch", properties.batchSize())
                        .update();
                removed += batch;
            } while (batch == properties.batchSize());
            log.info("Retention purge removed {} rows from {}", removed, table);
        } catch (RuntimeException e) {
            log.error("Retention purge of {} failed after {} rows", table, removed, e);
        }
    }
}
