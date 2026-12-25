package com.wfp.inventory.occupancy.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** Does a location hold stock (UC-INVENTORY-020)? */
public record LocationOccupancyResponse(
        @Schema(requiredMode = REQUIRED) UUID locationId,
        @Schema(requiredMode = REQUIRED, description = "True if any of the counts is above 0") boolean occupied,
        @Schema(requiredMode = REQUIRED, description = "Stock items with onHand above 0") long stockItemCount,
        @Schema(requiredMode = REQUIRED, description = "Serialized units located there") long inventoryUnitCount,
        @Schema(requiredMode = REQUIRED, description = "Quarantine lots whose goods are still there")
        long quarantineLotCount) {
}
