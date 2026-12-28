package com.wfp.inventory.adjustment.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inventory.adjustment.AdjustmentReason;
import com.wfp.inventory.quarantine.RejectionReason;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** An adjustment with its texts and units (UC-INVENTORY-010), for staff only. */
@Schema(name = "StockAdjustmentDetailResponse")
public record StockAdjustmentDetailResponse(
        @Schema(requiredMode = REQUIRED) UUID adjustmentId, @Schema(requiredMode = REQUIRED) UUID productId,
        @Schema(requiredMode = REQUIRED) String sku, @Schema(requiredMode = REQUIRED) UUID sellerId,
        @Schema(requiredMode = REQUIRED) UUID warehouseId, @Schema(requiredMode = REQUIRED) UUID locationId,
        @Schema(description = "Missing while the location is not known yet") String locationCode,
        @Schema(requiredMode = REQUIRED) int quantityDelta,
        @Schema(requiredMode = REQUIRED) AdjustmentReason reasonCode,
        @Schema(description = "DAMAGED only") RejectionReason damageReasonCode,
        @Schema(description = "DAMAGED only") UUID quarantineLotId,
        @Schema(requiredMode = REQUIRED) UUID adjustedByUserId, @Schema(requiredMode = REQUIRED) Instant adjustedAt,
        @Schema(requiredMode = REQUIRED, description = "Staff only") String note,
        @Schema(description = "What the seller was told") String sellerNote,
        @Schema(requiredMode = REQUIRED, description = "Empty for QUANTITY products") List<AdjustmentUnit> units,
        @Schema(description = "DAMAGED only") UUID quarantineLocationId,
        @Schema(requiredMode = REQUIRED, description = "Damage photos; DAMAGED only") List<UUID> attachmentIds) {
}
