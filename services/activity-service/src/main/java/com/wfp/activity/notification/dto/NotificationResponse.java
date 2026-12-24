package com.wfp.activity.notification.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** A notification as the caller sees it. {@code read} and {@code readAt} are the caller's own read state. */
public record NotificationResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Notification type, e.g. LOW_STOCK. Tolerate unknown values.")
        String type,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String body,
        @Schema(description = "Kind of the linked resource, e.g. PRODUCT. Tolerate unknown values.")
        String linkResourceType,
        UUID linkResourceId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant occurredAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean read,
        Instant readAt) {
}
