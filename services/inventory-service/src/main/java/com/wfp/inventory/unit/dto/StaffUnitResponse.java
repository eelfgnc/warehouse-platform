package com.wfp.inventory.unit.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inventory.unit.UnitStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** A serialized unit as warehouse staff see it in the list. Never returned to sellers. */
public record StaffUnitResponse(
        @Schema(requiredMode = REQUIRED) UUID unitId, @Schema(requiredMode = REQUIRED) String barcode,
        String manufacturerSerial, @Schema(requiredMode = REQUIRED) UUID productId,
        @Schema(description = "Missing while the product's details are unknown to inventory") String sku,
        @Schema(requiredMode = REQUIRED) UUID sellerId, @Schema(requiredMode = REQUIRED) UnitStatus status,
        @Schema(requiredMode = REQUIRED, description = "Where the unit is or was last") UUID warehouseId,
        @Schema(description = "Missing once the unit has left its location (picked and later)") UUID locationId,
        @Schema(description = "Missing without a location, or while it is unknown to inventory") String locationCode,
        @Schema(requiredMode = REQUIRED) Instant updatedAt) {
}
