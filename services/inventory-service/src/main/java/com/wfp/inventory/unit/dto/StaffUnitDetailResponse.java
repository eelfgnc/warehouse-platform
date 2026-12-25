package com.wfp.inventory.unit.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inventory.unit.StaffUnitHistoryCause;
import com.wfp.inventory.unit.UnitStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A unit with its location, reservation, lot and full history, oldest first. Never returned to sellers. */
public record StaffUnitDetailResponse(
        @Schema(requiredMode = REQUIRED) UUID unitId, @Schema(requiredMode = REQUIRED) String barcode,
        String manufacturerSerial, @Schema(requiredMode = REQUIRED) UUID productId,
        @Schema(description = "Missing while the product's details are unknown to inventory") String sku,
        @Schema(requiredMode = REQUIRED) UUID sellerId, @Schema(requiredMode = REQUIRED) UnitStatus status,
        @Schema(requiredMode = REQUIRED, description = "Where the unit is or was last") UUID warehouseId,
        @Schema(description = "Missing once the unit has left its location (picked and later)") UUID locationId,
        @Schema(description = "Missing without a location, or while it is unknown to inventory") String locationCode,
        @Schema(requiredMode = REQUIRED) Instant updatedAt,
        @Schema(description = "Set while reserved and kept after picking and shipping") UUID reservationId,
        @Schema(description = "Set if the unit is or was quarantined") UUID quarantineLotId,
        @Schema(requiredMode = REQUIRED) List<HistoryEntry> history) {

    @Schema(name = "StaffUnitHistoryEntry")
    public record HistoryEntry(
            @Schema(description = "Missing for the first entry") UnitStatus fromStatus,
            @Schema(requiredMode = REQUIRED) UnitStatus toStatus,
            @Schema(requiredMode = REQUIRED) StaffUnitHistoryCause cause,
            @Schema(description = "Shipment, reservation, order, adjustment, move or lot") UUID causeId,
            @Schema(requiredMode = REQUIRED) Instant occurredAt,
            @Schema(requiredMode = REQUIRED) UUID warehouseId,
            @Schema(description = "Location after the change") UUID locationId,
            String locationCode,
            @Schema(description = "The staff user; missing for system actions") UUID actorUserId) {
    }
}
