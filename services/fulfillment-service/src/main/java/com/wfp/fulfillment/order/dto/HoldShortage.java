package com.wfp.fulfillment.order.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** Why a reservation failed, per product (TL-32). Stored in {@code hold_shortages}; no warehouse data. */
public record HoldShortage(
        @Schema(requiredMode = REQUIRED) UUID productId, @Schema(requiredMode = REQUIRED) String sku,
        @Schema(requiredMode = REQUIRED) int requested,
        @Schema(requiredMode = REQUIRED, description = "Over all warehouses") long availableTotal,
        @Schema(requiredMode = REQUIRED,
                description = "INSUFFICIENT_STOCK, NOT_IN_SINGLE_WAREHOUSE or PRODUCT_INACTIVE") String reason) {
}
