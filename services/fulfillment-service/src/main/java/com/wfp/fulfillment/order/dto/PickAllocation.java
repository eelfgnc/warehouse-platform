package com.wfp.fulfillment.order.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** One entry of the pick list: what to take from one location (staff view only). */
public record PickAllocation(
        @Schema(requiredMode = REQUIRED) UUID allocationId, @Schema(requiredMode = REQUIRED) UUID productId,
        @Schema(requiredMode = REQUIRED) String sku, @Schema(requiredMode = REQUIRED) UUID locationId,
        @Schema(requiredMode = REQUIRED) String locationCode, @Schema(requiredMode = REQUIRED) int quantity,
        @Schema(requiredMode = REQUIRED, description = "Empty for products tracked by quantity") List<Unit> units) {

    @Schema(name = "PickUnit")
    public record Unit(
            @Schema(requiredMode = REQUIRED) UUID unitId, @Schema(requiredMode = REQUIRED) String barcode,
            String manufacturerSerial) {
    }
}
