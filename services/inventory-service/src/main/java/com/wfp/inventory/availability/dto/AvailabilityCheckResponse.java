package com.wfp.inventory.availability.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** Answer of the availability check. It carries no warehouse data (ADR-0017 C). */
public record AvailabilityCheckResponse(
        @Schema(requiredMode = REQUIRED) boolean fulfillable,
        @Schema(requiredMode = REQUIRED, description = "Empty exactly if fulfillable") List<Shortage> shortages) {

    @Schema(name = "AvailabilityShortage")
    public record Shortage(
            @Schema(requiredMode = REQUIRED) UUID productId,
            @Schema(requiredMode = REQUIRED) int requested,
            @Schema(requiredMode = REQUIRED, description = "Reservable stock summed over all warehouses")
            long availableTotal,
            @Schema(requiredMode = REQUIRED) ShortageReason reason) {
    }
}
