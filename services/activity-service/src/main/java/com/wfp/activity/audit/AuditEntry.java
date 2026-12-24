package com.wfp.activity.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One immutable row of the audit log, for reading; rows are written by {@link AuditEntryInsert}. */
@Entity
@Immutable
@Table(name = "audit_entry")
class AuditEntry {

    @Id
    private UUID id;
    @Column(name = "event_id")
    private UUID eventId;
    @Column(name = "event_type")
    private String eventType;
    @Column(name = "event_source")
    private String eventSource;
    @Column(name = "actor_id", columnDefinition = "text")
    private String actorId;
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "actor_roles", columnDefinition = "text[]")
    private String[] actorRoles;
    @Column(name = "seller_id")
    private UUID sellerId;
    @Column(name = "warehouse_id")
    private UUID warehouseId;
    private String action;
    @Column(name = "resource_type")
    private String resourceType;
    @Column(name = "resource_id")
    private String resourceId;
    @Column(name = "occurred_at")
    private Instant occurredAt;
    @Column(name = "trace_id")
    private String traceId;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String details;
    @Column(name = "recorded_at")
    private Instant recordedAt;

    protected AuditEntry() {
    }

    UUID getId() {
        return id;
    }

    UUID getEventId() {
        return eventId;
    }

    String getEventType() {
        return eventType;
    }

    String getEventSource() {
        return eventSource;
    }

    String getActorId() {
        return actorId;
    }

    List<String> getActorRoles() {
        return List.of(actorRoles);
    }

    UUID getSellerId() {
        return sellerId;
    }

    UUID getWarehouseId() {
        return warehouseId;
    }

    String getAction() {
        return action;
    }

    String getResourceType() {
        return resourceType;
    }

    String getResourceId() {
        return resourceId;
    }

    Instant getOccurredAt() {
        return occurredAt;
    }

    String getTraceId() {
        return traceId;
    }

    String getDetails() {
        return details;
    }

    Instant getRecordedAt() {
        return recordedAt;
    }
}
