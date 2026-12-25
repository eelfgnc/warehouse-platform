package com.wfp.activity.notification;

import com.wfp.activity.notification.dto.NotificationResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Notifications of an audience and the read marks of one user (architecture/database/activity-service.md section 3.5).
 * Every read and read mark is restricted to the caller's audience keys.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class NotificationRepository {

    private static final String SELECT = """
            SELECT n.id, n.type, n.title, n.body, n.link_resource_type, n.link_resource_id, n.occurred_at,
                n.created_at, r.read_at
            FROM notification n
            LEFT JOIN notification_read r ON r.notification_id = n.id AND r.user_id = :userId
            WHERE n.audience_key IN (:keys)""";
    /** Appended to a condition, hence the explicit leading blank (a text block would strip it). */
    private static final String UNREAD = " AND NOT EXISTS (SELECT 1 FROM notification_read x "
            + "WHERE x.user_id = :userId AND x.notification_id = n.id)";
    private static final String READ = " AND EXISTS (SELECT 1 FROM notification_read x "
            + "WHERE x.user_id = :userId AND x.notification_id = n.id)";

    private final JdbcClient jdbc;

    /** Does nothing if a notification with this dedup key exists. */
    void insertIfAbsent(UUID id, String dedupKey, NotificationDraft draft, String title, String body,
                        UUID sourceEventId, String sourceEventType, Instant createdAt) {
        Audience audience = draft.audience();
        jdbc.sql("""
                INSERT INTO notification (id, dedup_key, type, audience_type, audience_user_id, audience_seller_id,
                    audience_role, audience_warehouse_id, title, body, link_resource_type, link_resource_id,
                    source_event_id, source_event_type, occurred_at, created_at)
                VALUES (:id, :dedupKey, :type, :audienceType, :userId, :sellerId, :role, :warehouseId, :title, :body,
                    :linkType, :linkId, :eventId, :eventType, :occurredAt, :createdAt)
                ON CONFLICT (dedup_key) DO NOTHING
                """)
                .param("id", id).param("dedupKey", dedupKey).param("type", draft.type().name())
                .param("audienceType", audience.type()).param("userId", audience.userId(), Types.OTHER)
                .param("sellerId", audience.sellerId(), Types.OTHER).param("role", audience.role(), Types.VARCHAR)
                .param("warehouseId", audience.warehouseId(), Types.OTHER)
                .param("title", title).param("body", body)
                .param("linkType", draft.type().getLinkResourceType()).param("linkId", draft.linkId())
                .param("eventId", sourceEventId, Types.OTHER)
                .param("eventType", sourceEventType, Types.VARCHAR)
                .param("occurredAt", draft.occurredAt().atOffset(ZoneOffset.UTC))
                .param("createdAt", createdAt.atOffset(ZoneOffset.UTC))
                .update();
    }

    /**
     * Newest first, the ID breaks ties. {@code read} is {@code null} for read and unread.
     *
     * <p>Each key is its own ordered range of {@code ix_notification_audience}, and the ranges are merged. With one
     * {@code audience_key IN (...)} PostgreSQL walks the creation time index instead and filters, which reads the
     * whole table for a caller with few notifications.
     */
    List<NotificationResponse> find(UUID userId, List<String> keys, Boolean read, int limit, long offset) {
        return jdbc.sql("""
                        SELECT p.*, r.read_at
                        FROM (
                            SELECT x.* FROM unnest(ARRAY[:keys]) AS k(audience_key)
                            CROSS JOIN LATERAL (
                                SELECT n.id, n.type, n.title, n.body, n.link_resource_type, n.link_resource_id,
                                    n.occurred_at, n.created_at
                                FROM notification n
                                WHERE n.audience_key = k.audience_key""" + condition(read) + """

                                ORDER BY n.created_at DESC, n.id DESC
                                LIMIT :upTo) x
                            ORDER BY x.created_at DESC, x.id DESC
                            LIMIT :limit OFFSET :offset) p
                        LEFT JOIN notification_read r ON r.notification_id = p.id AND r.user_id = :userId
                        ORDER BY p.created_at DESC, p.id DESC
                        """)
                .param("userId", userId).param("keys", keys).param("upTo", offset + limit)
                .param("limit", limit).param("offset", offset)
                .query((rs, i) -> map(rs)).list();
    }

    long count(UUID userId, List<String> keys, Boolean read) {
        var statement = jdbc.sql("SELECT count(*) FROM notification n WHERE n.audience_key IN (:keys)"
                + condition(read)).param("keys", keys);
        if (read != null) {
            statement = statement.param("userId", userId);
        }
        return statement.query(Long.class).single();
    }

    /** Empty when the notification does not exist or is not addressed to these keys. */
    Optional<NotificationResponse> findById(UUID userId, List<String> keys, UUID id) {
        return jdbc.sql(SELECT + " AND n.id = :id")
                .param("userId", userId).param("keys", keys).param("id", id)
                .query((rs, i) -> map(rs)).list().stream().findFirst();
    }

    /**
     * Does nothing for a notification that is already read (the first {@code readAt} stays) or not addressed to the
     * keys. {@code FOR KEY SHARE} skips a row that the retention purge deletes at the same time instead of failing
     * on the foreign key.
     */
    void markRead(UUID userId, List<String> keys, UUID id) {
        jdbc.sql("""
                INSERT INTO notification_read (user_id, notification_id)
                SELECT :userId, n.id FROM notification n WHERE n.id = :id AND n.audience_key IN (:keys)
                FOR KEY SHARE
                ON CONFLICT DO NOTHING
                """).param("userId", userId).param("keys", keys).param("id", id).update();
    }

    /**
     * One statement: it marks what is committed when it starts; later notifications stay unread (UC-ACTIVITY-007 A3).
     * The fixed insert order keeps two concurrent calls of one user from deadlocking.
     */
    void markAllRead(UUID userId, List<String> keys) {
        jdbc.sql("""
                INSERT INTO notification_read (user_id, notification_id)
                SELECT :userId, n.id FROM notification n WHERE n.audience_key IN (:keys)""" + UNREAD + """

                ORDER BY n.id
                FOR KEY SHARE
                ON CONFLICT DO NOTHING
                """).param("userId", userId).param("keys", keys).update();
    }

    private static String condition(Boolean read) {
        if (read == null) {
            return "";
        }
        return read ? READ : UNREAD;
    }

    private static NotificationResponse map(ResultSet rs) throws SQLException {
        Instant readAt = instant(rs, "read_at");
        return new NotificationResponse(rs.getObject("id", UUID.class), rs.getString("type"), rs.getString("title"),
                rs.getString("body"), rs.getString("link_resource_type"),
                rs.getObject("link_resource_id", UUID.class), instant(rs, "occurred_at"), instant(rs, "created_at"),
                readAt != null, readAt);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
