package com.wfp.inbound.shipment.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inbound.shipment.ShipmentStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.UUID;

/** One item of the staff list (UC-INBOUND-007). */
public record StaffShipmentSummaryResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String shipmentNumber,
        @Schema(requiredMode = REQUIRED) UUID sellerId, @Schema(requiredMode = REQUIRED) UUID warehouseId,
        String warehouseCode, @Schema(requiredMode = REQUIRED) ShipmentStatus status, LocalDate expectedArrivalDate,
        @Schema(requiredMode = REQUIRED) int lineCount, @Schema(requiredMode = REQUIRED) long totalExpectedQuantity,
        @Schema(description = "Set at receipt") Boolean hasDiscrepancy,
        @Schema(requiredMode = REQUIRED) long version) {
}
