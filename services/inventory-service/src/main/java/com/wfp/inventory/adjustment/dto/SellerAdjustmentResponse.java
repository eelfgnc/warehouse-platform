package com.wfp.inventory.adjustment.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inventory.adjustment.AdjustmentReason;
import com.wfp.inventory.quarantine.RejectionReason;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/**
 * A correction as its seller sees it (UC-INVENTORY-001 BR-4): a change of the product total. No warehouse, location,
 * staff user or note; the {@code sellerNote} reaches the seller in the notification (TL-21).
 */
@Schema(name = "SellerAdjustmentResponse")
public record SellerAdjustmentResponse(
        @Schema(requiredMode = REQUIRED) UUID adjustmentId, @Schema(requiredMode = REQUIRED) int quantityDelta,
        @Schema(requiredMode = REQUIRED) AdjustmentReason reasonCode,
        @Schema(description = "DAMAGED only") RejectionReason damageReasonCode,
        @Schema(requiredMode = REQUIRED) Instant adjustedAt) {
}
