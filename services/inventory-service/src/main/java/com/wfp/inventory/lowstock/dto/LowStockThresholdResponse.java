package com.wfp.inventory.lowstock.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inventory.lowstock.AlertState;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** A threshold with its alert state. No warehouse data (ADR-0017 C). */
public record LowStockThresholdResponse(
        @Schema(requiredMode = REQUIRED) UUID productId, @Schema(requiredMode = REQUIRED) String sku,
        @Schema(requiredMode = REQUIRED) int threshold, @Schema(requiredMode = REQUIRED) AlertState alertState,
        @Schema(description = "When the stock last fell below the threshold") Instant lastDetectedAt,
        @Schema(description = "When the alert was last cleared") Instant lastResolvedAt,
        @Schema(requiredMode = REQUIRED) long version) {
}
