package com.wfp.inventory.stockitem.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inventory.readmodel.TrackingMode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** Sellable stock of one product at one location, for warehouse staff. Never returned to sellers. */
public record StockItemResponse(
        @Schema(requiredMode = REQUIRED) UUID stockItemId, @Schema(requiredMode = REQUIRED) UUID productId,
        @Schema(description = "Missing while the product's details are unknown to inventory") String sku,
        @Schema(requiredMode = REQUIRED) UUID sellerId, @Schema(requiredMode = REQUIRED) TrackingMode trackingMode,
        @Schema(requiredMode = REQUIRED) UUID warehouseId, @Schema(requiredMode = REQUIRED) UUID locationId,
        @Schema(description = "Missing while the location is unknown to inventory") String locationCode,
        @Schema(requiredMode = REQUIRED) int onHand, @Schema(requiredMode = REQUIRED) int reserved,
        @Schema(requiredMode = REQUIRED) int available, Instant lastMovementAt) {
}
