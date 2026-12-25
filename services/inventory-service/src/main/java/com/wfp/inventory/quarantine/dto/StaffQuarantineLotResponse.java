package com.wfp.inventory.quarantine.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inventory.quarantine.LotSource;
import com.wfp.inventory.quarantine.LotStatus;
import com.wfp.inventory.readmodel.TrackingMode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** A lot as warehouse staff see it in the list. Never returned to sellers. */
public record StaffQuarantineLotResponse(
        @Schema(requiredMode = REQUIRED) UUID lotId, @Schema(requiredMode = REQUIRED) String lotNumber,
        @Schema(requiredMode = REQUIRED) UUID productId, @Schema(requiredMode = REQUIRED) String sku,
        @Schema(requiredMode = REQUIRED) TrackingMode trackingMode, @Schema(requiredMode = REQUIRED) int quantity,
        @Schema(requiredMode = REQUIRED) LotStatus status, @Schema(requiredMode = REQUIRED) LotSource sourceType,
        @Schema(description = "Lots from an inspection only") String sourceShipmentNumber,
        @Schema(requiredMode = REQUIRED) Instant createdAt, @Schema(requiredMode = REQUIRED) long version,
        @Schema(requiredMode = REQUIRED) UUID sellerId, @Schema(requiredMode = REQUIRED) UUID warehouseId,
        @Schema(requiredMode = REQUIRED) UUID locationId, String locationCode) {
}
