package com.wfp.inventory.lowstock.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** UC-INVENTORY-004. */
public record SetLowStockThresholdRequest(
        @NotNull @Min(1) @Schema(description = "Alert when the total available stock is below this number")
        Integer threshold,
        @Schema(description = "Required when the product has a threshold already: its current version")
        Long version) {
}
