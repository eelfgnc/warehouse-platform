package com.wfp.activity.audit.dto;

import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * {@code data} of {@code audit.AuditRecorded.v1} (events.md). The rules on it are checked by
 * {@code AuditRecordingService}; {@code occurredAt} stays text here so that only an ISO-8601 instant is accepted
 * (not, for example, a number).
 */
public record AuditRecorded(String actorId, List<String> actorRoles, UUID sellerId, UUID warehouseId,
                            String action, String resourceType, String resourceId, String occurredAt,
                            String traceId, JsonNode details) {
}
