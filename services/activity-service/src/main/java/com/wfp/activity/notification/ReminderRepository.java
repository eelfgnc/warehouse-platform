package com.wfp.activity.notification;

import com.wfp.activity.common.util.Ids;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code scheduled_reminder} (architecture/database/activity-service.md section 3.6). There is at most one row per lot
 * ({@code uq_scheduled_reminder_subject}), and only a {@code PENDING} row ever changes its status.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ReminderRepository {

    private static final String TYPE = "QUARANTINE_DECISION";
    private static final String SUBJECT = "QUARANTINE_LOT";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** A due reminder, as far as the job needs it to page. */
    record Due(UUID id, Instant dueAt) {
    }

    /** A reminder that this transaction has locked. */
    record Pending(UUID id, UUID lotId, UUID sellerId, Instant dueAt, Map<String, String> values) {
    }

    /** Does nothing if the lot has a reminder already, pending or finished (also a tombstone of {@link #cancel}). */
    void schedule(UUID lotId, UUID sellerId, Instant dueAt, Map<String, String> values, UUID eventId, Instant now) {
        jdbc.sql("""
                INSERT INTO scheduled_reminder (id, reminder_type, subject_type, subject_id, seller_id, due_at,
                    payload, created_by_event_id, created_at, updated_at)
                VALUES (:id, :type, :subject, :lotId, :sellerId, :dueAt, CAST(:payload AS jsonb), :eventId, :now, :now)
                ON CONFLICT (reminder_type, subject_id) DO NOTHING
                """)
                .param("id", Ids.newId()).param("type", TYPE).param("subject", SUBJECT).param("lotId", lotId)
                .param("sellerId", sellerId).param("dueAt", utc(dueAt))
                .param("payload", json.writeValueAsString(values)).param("eventId", eventId).param("now", utc(now))
                .update();
    }

    /**
     * Cancels the pending reminder of the lot, or, if the lot has none yet (the decision overtook the creation,
     * UC-ACTIVITY-006 A2), leaves a cancelled tombstone. A sent reminder stays as it is (A1). One statement, so the
     * row lock serialises it with the job (E1): if the job holds the row, this waits and then finds it sent.
     */
    void cancel(UUID lotId, UUID sellerId, UUID eventId, Instant now) {
        jdbc.sql("""
                INSERT INTO scheduled_reminder AS r (id, reminder_type, subject_type, subject_id, seller_id, due_at,
                    status, cancelled_by_event_id, cancelled_at, created_at, updated_at)
                VALUES (:id, :type, :subject, :lotId, :sellerId, :now, 'CANCELLED', :eventId, :now, :now, :now)
                ON CONFLICT (reminder_type, subject_id) DO UPDATE
                    SET status = 'CANCELLED', cancelled_by_event_id = :eventId, cancelled_at = :now,
                        updated_at = :now, version = r.version + 1
                    WHERE r.status = 'PENDING'
                """)
                .param("id", Ids.newId()).param("type", TYPE).param("subject", SUBJECT).param("lotId", lotId)
                .param("sellerId", sellerId).param("eventId", eventId).param("now", utc(now))
                .update();
    }

    /**
     * The next pending reminders due at {@code now}, oldest first, after the given one. The position lets a run pass
     * over a reminder that fails instead of reading it again and again. Nothing is locked here.
     */
    List<Due> findDue(Instant now, Due after, int limit) {
        return jdbc.sql("""
                        SELECT id, due_at FROM scheduled_reminder
                        WHERE status = 'PENDING' AND due_at <= :now AND (due_at, id) > (:afterDueAt, :afterId)
                        ORDER BY due_at, id LIMIT :limit
                        """)
                .param("now", utc(now)).param("afterDueAt", utc(after.dueAt())).param("afterId", after.id())
                .param("limit", limit)
                .query((rs, i) -> new Due(rs.getObject("id", UUID.class),
                        rs.getObject("due_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    /**
     * Locks the reminder until the transaction ends. Empty if it is no longer pending or somebody else holds it
     * (another instance sending it, or a cancellation).
     */
    Optional<Pending> lockPending(UUID id) {
        return jdbc.sql("""
                        SELECT id, subject_id, seller_id, due_at, payload FROM scheduled_reminder
                        WHERE id = :id AND status = 'PENDING'
                        FOR UPDATE SKIP LOCKED
                        """)
                .param("id", id)
                .query((rs, i) -> new Pending(rs.getObject("id", UUID.class), rs.getObject("subject_id", UUID.class),
                        rs.getObject("seller_id", UUID.class),
                        rs.getObject("due_at", OffsetDateTime.class).toInstant(),
                        json.readValue(rs.getString("payload"), new TypeReference<Map<String, String>>() { })))
                .optional();
    }

    void markSent(UUID id, UUID notificationId, Instant now) {
        jdbc.sql("""
                UPDATE scheduled_reminder SET status = 'SENT', sent_at = :now, notification_id = :notificationId,
                    updated_at = :now, version = version + 1
                WHERE id = :id
                """).param("id", id).param("notificationId", notificationId).param("now", utc(now)).update();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
