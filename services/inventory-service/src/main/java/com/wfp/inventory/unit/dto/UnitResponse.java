package com.wfp.inventory.unit.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inventory.unit.UnitStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** A serialized unit as its seller sees it: no warehouse, location or reservation data (UC-INVENTORY-002). */
public record UnitResponse(
        @Schema(requiredMode = REQUIRED) UUID unitId, @Schema(requiredMode = REQUIRED) String barcode,
        String manufacturerSerial, @Schema(requiredMode = REQUIRED) UUID productId,
        @Schema(description = "Missing while the product's details are unknown to inventory") String sku,
        @Schema(requiredMode = REQUIRED) UnitStatus status, @Schema(requiredMode = REQUIRED) Instant updatedAt) {
}
