package com.wfp.activity.audit;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A checked entry to insert; {@code details} is the JSON text of an object. */
record NewAuditEntry(UUID id, UUID eventId, String eventType, String eventSource, String actorId,
                     List<String> actorRoles, UUID sellerId, UUID warehouseId, String action, String resourceType,
                     String resourceId, Instant occurredAt, String traceId, String details, Instant recordedAt) {
}
