package com.wfp.activity.audit.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.fasterxml.jackson.annotation.JsonRawValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The full entry of the staff view, for the list and the detail alike (UC-ACTIVITY-003, TL-20).
 *
 * @param details JSON text of an object, written into the response as stored: parsing it could change numbers or
 *                drop {@code null} members
 */
public record AuditEntryResponse(
        @Schema(requiredMode = REQUIRED) UUID id,
        @Schema(requiredMode = REQUIRED) UUID eventId,
        @Schema(requiredMode = REQUIRED, description = "Producing service, e.g. /inventory-service.") String source,
        @Schema(requiredMode = REQUIRED, description = "User ID or system:<service>.") String actorId,
        @Schema(requiredMode = REQUIRED, description = "Empty for a user without a platform role.")
        List<String> actorRoles,
        UUID sellerId,
        UUID warehouseId,
        @Schema(requiredMode = REQUIRED) String action,
        @Schema(requiredMode = REQUIRED) String resourceType,
        @Schema(requiredMode = REQUIRED) String resourceId,
        @Schema(requiredMode = REQUIRED) Instant occurredAt,
        @Schema(requiredMode = REQUIRED) Instant recordedAt,
        String traceId,
        @Schema(requiredMode = REQUIRED, types = "object") @JsonRawValue String details) {
}
