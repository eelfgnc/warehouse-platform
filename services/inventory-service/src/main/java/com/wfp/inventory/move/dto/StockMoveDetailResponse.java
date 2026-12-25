package com.wfp.inventory.move.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A move with its note and units (UC-INVENTORY-021), for staff only. */
@Schema(name = "StockMoveDetailResponse")
public record StockMoveDetailResponse(
        @Schema(requiredMode = REQUIRED) UUID moveId, @Schema(requiredMode = REQUIRED) UUID productId,
        @Schema(requiredMode = REQUIRED) String sku, @Schema(requiredMode = REQUIRED) UUID sellerId,
        @Schema(requiredMode = REQUIRED) UUID warehouseId, @Schema(requiredMode = REQUIRED) UUID fromLocationId,
        @Schema(description = "Missing while the location is not known yet") String fromLocationCode,
        @Schema(requiredMode = REQUIRED) UUID toLocationId,
        @Schema(description = "Missing while the location is not known yet") String toLocationCode,
        @Schema(requiredMode = REQUIRED, description = "SERIALIZED: the number of units") int quantity,
        @Schema(requiredMode = REQUIRED) UUID movedByUserId, @Schema(requiredMode = REQUIRED) Instant movedAt,
        @Schema(description = "Staff only") String note,
        @Schema(requiredMode = REQUIRED, description = "Empty for QUANTITY products") List<MoveUnit> units) {
}
