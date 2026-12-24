package com.wfp.inventory.unit.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inventory.unit.UnitHistoryCause;
import com.wfp.inventory.unit.UnitStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A unit with its status history, oldest first. The cause is the type only, no order or shipment (OD-1). */
public record UnitDetailResponse(
        @Schema(requiredMode = REQUIRED) UUID unitId, @Schema(requiredMode = REQUIRED) String barcode,
        String manufacturerSerial, @Schema(requiredMode = REQUIRED) UUID productId,
        @Schema(description = "Missing while the product's details are unknown to inventory") String sku,
        @Schema(requiredMode = REQUIRED) UnitStatus status, @Schema(requiredMode = REQUIRED) Instant updatedAt,
        @Schema(requiredMode = REQUIRED) List<HistoryEntry> history) {

    @Schema(name = "UnitHistoryEntry")
    public record HistoryEntry(
            @Schema(description = "Missing for the first entry") UnitStatus fromStatus,
            @Schema(requiredMode = REQUIRED) UnitStatus toStatus,
            @Schema(requiredMode = REQUIRED) UnitHistoryCause cause,
            @Schema(requiredMode = REQUIRED) Instant occurredAt) {
    }
}
