package com.wfp.activity.common.retention;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.activity.support.IntegrationTestBase;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** UC-ACTIVITY-008: what the daily purge removes and what it keeps, to the millisecond, with a fixed clock. */
class RetentionJobIntegrationTest extends IntegrationTestBase {

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    private static final Duration MILLI = Duration.ofMillis(1);
    private static final Duration DAYS_30 = Duration.ofDays(30);
    private static final Duration DAYS_90 = Duration.ofDays(90);

    @Autowired RetentionJob scheduledJob;
    @Autowired RetentionProperties defaults;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void emptyTables() {
        jdbc.sql("DELETE FROM scheduled_reminder").update();
        jdbc.sql("DELETE FROM notification").update();
        jdbc.sql("DELETE FROM processed_event").update();
    }

    /** A batch of 2, so that more than one batch is needed. */
    private RetentionJob job() {
        return new RetentionJob(jdbc, Clock.fixed(NOW, ZoneOffset.UTC),
                new RetentionProperties(DAYS_90, DAYS_90, DAYS_30, 2));
    }

    private static OffsetDateTime ago(Duration age) {
        return NOW.minus(age).atOffset(ZoneOffset.UTC);
    }

    private UUID notification(Duration age) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO notification (id, dedup_key, type, audience_type, audience_role, title, body,
                            occurred_at, created_at)
                        VALUES (?, ?, 'LOW_STOCK', 'ROLE', 'ADMIN', 't', 'b', ?, ?)""")
                .params(id, id.toString(), ago(age), ago(age)).update();
        jdbc.sql("INSERT INTO notification_read (user_id, notification_id) VALUES (?, ?)")
                .params(UUID.randomUUID(), id).update();
        return id;
    }

    /** Created 200 days ago; {@code finished} is the age of its last change. */
    private UUID reminder(String status, Duration finished, UUID notificationId) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO scheduled_reminder (id, reminder_type, subject_type, subject_id, seller_id, due_at,
                            status, sent_at, cancelled_at, notification_id, created_at, updated_at)
                        VALUES (?, 'QUARANTINE_DECISION', 'QUARANTINE_LOT', ?, ?, ?, ?, ?, ?,
                            CAST(? AS uuid), ?, ?)""")
                .params(id, UUID.randomUUID(), UUID.randomUUID(), ago(Duration.ofDays(186)), status,
                        "SENT".equals(status) ? ago(finished) : null,
                        "CANCELLED".equals(status) ? ago(finished) : null,
                        notificationId == null ? null : notificationId.toString(),
                        ago(Duration.ofDays(200)), ago(finished))
                .update();
        return id;
    }

    private UUID inbox(Duration age) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO processed_event (event_id, event_type, topic, processed_at) VALUES (?, 't', 'r', ?)")
                .params(id, ago(age)).update();
        return id;
    }

    private UUID auditEntry(Duration age) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO audit_entry (id, event_id, event_type, event_source, actor_id, actor_roles, action,
                            resource_type, resource_id, occurred_at, recorded_at)
                        VALUES (?, ?, 'audit.AuditRecorded.v1', '/test', 'system:test', '{SYSTEM}', 'STOCK_ADJUSTED',
                            'PRODUCT', 'p', ?, ?)""")
                .params(id, UUID.randomUUID(), ago(age), ago(age)).update();
        return id;
    }

    private boolean exists(String table, String column, UUID id) {
        return jdbc.sql("SELECT count(*) FROM " + table + " WHERE " + column + " = ?").param(id)
                .query(Long.class).single() > 0;
    }

    /** UC-ACTIVITY-008 AC1 and BR-1: older than 90 days goes, with its read marks; 90 days and younger stays. */
    @Test
    void uc008_ac1_notificationsOlderThan90DaysAreDeletedWithTheirReadMarks() {
        UUID day91 = notification(Duration.ofDays(91));
        UUID justOver = notification(DAYS_90.plus(MILLI));
        UUID older = notification(Duration.ofDays(400));
        UUID exactly = notification(DAYS_90);
        UUID day89 = notification(Duration.ofDays(89));

        job().purge();

        for (UUID gone : new UUID[] {day91, justOver, older}) {
            assertThat(exists("notification", "id", gone)).isFalse();
            assertThat(exists("notification_read", "notification_id", gone)).isFalse();
        }
        for (UUID kept : new UUID[] {exactly, day89}) {
            assertThat(exists("notification", "id", kept)).isTrue();
            assertThat(exists("notification_read", "notification_id", kept)).isTrue();
        }
    }

    /** UC-ACTIVITY-008 AC2 and BR-2: finished reminders 90 days after finishing; pending ones never. */
    @Test
    void uc008_ac2_finishedRemindersAreDeletedAndPendingOnesKept() {
        UUID sent = reminder("SENT", Duration.ofDays(91), null);
        UUID cancelled = reminder("CANCELLED", DAYS_90.plus(MILLI), null);
        UUID third = reminder("SENT", Duration.ofDays(120), null);
        UUID recent = reminder("SENT", DAYS_90, null);
        UUID recentlyCancelled = reminder("CANCELLED", Duration.ofDays(89), null);
        UUID pending = reminder("PENDING", Duration.ofDays(200), null);

        job().purge();

        for (UUID gone : new UUID[] {sent, cancelled, third}) {
            assertThat(exists("scheduled_reminder", "id", gone)).isFalse();
        }
        for (UUID kept : new UUID[] {recent, recentlyCancelled, pending}) {
            assertThat(exists("scheduled_reminder", "id", kept)).isTrue();
        }
    }

    /** UC-ACTIVITY-008 main flow step 1: a purged notification leaves its reminder, without the reference. */
    @Test
    void uc008_theReferenceOfAReminderToAPurgedNotificationIsCleared() {
        UUID old = notification(Duration.ofDays(91));
        UUID reminder = reminder("SENT", Duration.ofDays(1), old);

        job().purge();

        assertThat(jdbc.sql("SELECT notification_id IS NULL FROM scheduled_reminder WHERE id = ?").param(reminder)
                .query(Boolean.class).single()).isTrue();
    }

    /** UC-ACTIVITY-008 AC3 and BR-3. */
    @Test
    void uc008_ac3_inboxRowsOlderThan30DaysAreDeleted() {
        UUID day31 = inbox(Duration.ofDays(31));
        UUID justOver = inbox(DAYS_30.plus(MILLI));
        UUID third = inbox(Duration.ofDays(60));
        UUID exactly = inbox(DAYS_30);
        UUID day29 = inbox(Duration.ofDays(29));

        job().purge();

        for (UUID gone : new UUID[] {day31, justOver, third}) {
            assertThat(exists("processed_event", "event_id", gone)).isFalse();
        }
        assertThat(exists("processed_event", "event_id", exactly)).isTrue();
        assertThat(exists("processed_event", "event_id", day29)).isTrue();
    }

    /** UC-ACTIVITY-008 AC4 and BR-4: audit entries are kept indefinitely, however old they are. */
    @Test
    void uc008_ac4_auditEntriesAreNeverDeleted() {
        UUID ancient = auditEntry(Duration.ofDays(20 * 365));
        UUID old = auditEntry(Duration.ofDays(91));
        long before = jdbc.sql("SELECT count(*) FROM audit_entry").query(Long.class).single();

        job().purge();
        scheduledJob.purge();

        assertThat(jdbc.sql("SELECT count(*) FROM audit_entry").query(Long.class).single()).isEqualTo(before);
        assertThat(exists("audit_entry", "id", ancient)).isTrue();
        assertThat(exists("audit_entry", "id", old)).isTrue();
    }

    /** UC-ACTIVITY-008 BR-5 and A1: the running application uses the documented periods; a second run is harmless. */
    @Test
    void uc008_br5_a1_theDefaultsAreTheDocumentedPeriods() {
        assertThat(defaults).isEqualTo(new RetentionProperties(DAYS_90, DAYS_90, DAYS_30, 1000));
        UUID gone = notification(Duration.ofDays(91));
        UUID kept = notification(Duration.ofDays(89));

        scheduledJob.purge();
        scheduledJob.purge();

        assertThat(exists("notification", "id", gone)).isFalse();
        assertThat(exists("notification", "id", kept)).isTrue();
    }

    /** UC-ACTIVITY-008 E1: a failing table is retried by the next run and does not hold up the others. */
    @Test
    void uc008_e1_aFailingTableDoesNotStopTheOthers() {
        UUID notification = notification(Duration.ofDays(91));
        UUID row = inbox(Duration.ofDays(31));
        executeAsOwner("""
                CREATE FUNCTION fail_purge() RETURNS trigger LANGUAGE plpgsql AS
                $$ BEGIN RAISE EXCEPTION 'injected'; END $$;
                CREATE TRIGGER fail_purge BEFORE DELETE ON notification
                    FOR EACH ROW EXECUTE FUNCTION fail_purge()""");
        try {
            job().purge();
            assertThat(exists("notification", "id", notification)).isTrue();
            assertThat(exists("processed_event", "event_id", row)).isFalse();
        } finally {
            executeAsOwner("DROP TRIGGER fail_purge ON notification; DROP FUNCTION fail_purge()");
        }

        job().purge();

        assertThat(exists("notification", "id", notification)).isFalse();
    }
}
