package com.wfp.inventory.stocksummary.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inventory.readmodel.TrackingMode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * Stock totals of one product across all warehouses (UC-INVENTORY-001). No warehouse, location, reservation or staff
 * data (ADR-0017 C).
 */
public record StockSummaryResponse(
        @Schema(requiredMode = REQUIRED) UUID productId, @Schema(requiredMode = REQUIRED) String sku,
        @Schema(requiredMode = REQUIRED) String name, @Schema(requiredMode = REQUIRED) TrackingMode trackingMode,
        @Schema(requiredMode = REQUIRED) boolean active,
        @Schema(requiredMode = REQUIRED, description = "Sellable stock; without quarantined and picked goods")
        int onHand,
        @Schema(requiredMode = REQUIRED, description = "onHand minus reserved") int available,
        @Schema(requiredMode = REQUIRED, description = "Held for active reservations") int reserved,
        @Schema(requiredMode = REQUIRED, description = "In quarantine; not part of onHand or available")
        int quarantined,
        @Schema(description = "Low-stock threshold, if one is set") Integer threshold,
        @Schema(description = "Version of the threshold, to change it; present exactly when threshold is")
        Long thresholdVersion,
        @Schema(requiredMode = REQUIRED) boolean lowStock) {
}
