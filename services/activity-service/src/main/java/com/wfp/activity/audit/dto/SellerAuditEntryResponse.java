package com.wfp.activity.audit.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One entry as a seller sees it (UC-ACTIVITY-002 main flow 3, BR-3). It deliberately is not derived from
 * {@link AuditEntryResponse}: a column or field added for staff never reaches sellers on its own.
 */
public record SellerAuditEntryResponse(
        @Schema(requiredMode = REQUIRED) UUID id,
        @Schema(requiredMode = REQUIRED) String action,
        @Schema(requiredMode = REQUIRED) String resourceType,
        @Schema(requiredMode = REQUIRED) String resourceId,
        @Schema(requiredMode = REQUIRED) Instant occurredAt,
        @Schema(requiredMode = REQUIRED, description = "Roles of the actor, never who it was. SYSTEM for automatic "
                + "actions; empty for a user without a platform role.")
        List<String> actorRoles) {
}
