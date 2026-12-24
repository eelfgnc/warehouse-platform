package com.wfp.activity.audit;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Plain SQL, because {@code ON CONFLICT DO NOTHING} is the permanent duplicate guard: it still works when the
 * inbox row of the event has been purged (UC-ACTIVITY-001 A1).
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AuditEntryInsertImpl implements AuditEntryInsert {

    private final JdbcClient jdbc;

    @Override
    public boolean insertIfAbsent(NewAuditEntry entry) {
        return jdbc.sql("""
                        INSERT INTO audit_entry (id, event_id, event_type, event_source, actor_id, actor_roles,
                            seller_id, warehouse_id, action, resource_type, resource_id, occurred_at, trace_id,
                            details, recorded_at)
                        VALUES (:id, :eventId, :eventType, :eventSource, :actorId, :actorRoles,
                            :sellerId, :warehouseId, :action, :resourceType, :resourceId, :occurredAt, :traceId,
                            CAST(:details AS jsonb), :recordedAt)
                        ON CONFLICT (event_id) DO NOTHING
                        """)
                .param("id", entry.id())
                .param("eventId", entry.eventId())
                .param("eventType", entry.eventType())
                .param("eventSource", entry.eventSource())
                .param("actorId", entry.actorId())
                .param("actorRoles", entry.actorRoles().toArray(String[]::new))
                .param("sellerId", entry.sellerId())
                .param("warehouseId", entry.warehouseId())
                .param("action", entry.action())
                .param("resourceType", entry.resourceType())
                .param("resourceId", entry.resourceId())
                .param("occurredAt", utc(entry.occurredAt()))
                .param("traceId", entry.traceId())
                .param("details", entry.details())
                .param("recordedAt", utc(entry.recordedAt()))
                .update() == 1;
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
