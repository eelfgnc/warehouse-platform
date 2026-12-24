package com.wfp.attachment.attachment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/**
 * Metadata of an attachment (UC-ATTACHMENT-002). Carries no warehouse data.
 *
 * @param uploadedBy   uploader user ID, for staff and Admin callers only
 * @param resourceType first business record that references the attachment, only when linked
 */
public record AttachmentResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String fileName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                allowableValues = {"image/jpeg", "image/png", "image/webp", "application/pdf"}) String contentType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long sizeBytes,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String checksumSha256,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                allowableValues = {"SELLER", "WAREHOUSE_WORKER", "WAREHOUSE_MANAGER", "ADMIN"}) String uploadedByRole,
        UUID uploadedBy,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean linked,
        Instant linkedAt,
        @Schema(allowableValues = {"INBOUND_SHIPMENT", "FULFILLMENT_ORDER", "QUARANTINE_LOT"}) String resourceType,
        UUID resourceId,
        Instant lastValidatedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long version) {
}
