package com.wfp.inbound.shipment.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inbound.shipment.ShipmentStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One item of the seller list (UC-INBOUND-006). No warehouse data (ADR-0017 C). */
public record ShipmentSummaryResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String shipmentNumber,
        @Schema(requiredMode = REQUIRED) ShipmentStatus status, LocalDate expectedArrivalDate,
        @Schema(requiredMode = REQUIRED) int lineCount, @Schema(requiredMode = REQUIRED) long totalExpectedQuantity,
        @Schema(description = "Set at receipt") Boolean hasDiscrepancy,
        @Schema(requiredMode = REQUIRED) Instant createdAt, Instant submittedAt, Instant completedAt,
        @Schema(requiredMode = REQUIRED) long version) {
}
