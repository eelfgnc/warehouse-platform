package com.wfp.inventory.move.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** A move in the list (UC-INVENTORY-021), for staff only. */
@Schema(name = "StockMoveResponse")
public record StockMoveResponse(
        @Schema(requiredMode = REQUIRED) UUID moveId, @Schema(requiredMode = REQUIRED) UUID productId,
        @Schema(requiredMode = REQUIRED) String sku, @Schema(requiredMode = REQUIRED) UUID sellerId,
        @Schema(requiredMode = REQUIRED) UUID warehouseId, @Schema(requiredMode = REQUIRED) UUID fromLocationId,
        @Schema(description = "Missing while the location is not known yet") String fromLocationCode,
        @Schema(requiredMode = REQUIRED) UUID toLocationId,
        @Schema(description = "Missing while the location is not known yet") String toLocationCode,
        @Schema(requiredMode = REQUIRED, description = "SERIALIZED: the number of units") int quantity,
        @Schema(requiredMode = REQUIRED) UUID movedByUserId, @Schema(requiredMode = REQUIRED) Instant movedAt) {
}
