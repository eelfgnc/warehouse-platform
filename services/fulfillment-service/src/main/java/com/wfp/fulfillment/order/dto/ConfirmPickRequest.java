package com.wfp.fulfillment.order.dto;

import com.wfp.fulfillment.common.validation.NoNul;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

/**
 * UC-FULFILLMENT-010: what the worker took, one entry per allocation of the pick list. Whether it is what the pick list
 * asks for is a business rule ({@code PICK_MISMATCH}), so a wrong quantity or barcode passes the validation here.
 */
@Schema(name = "ConfirmPickRequest")
public record ConfirmPickRequest(
        @NotNull @Schema(description = "The current version of the order") Long version,
        @NotEmpty List<@NotNull @Valid Entry> allocations) {

    @Schema(name = "ConfirmPickAllocation")
    public record Entry(
            @NotNull @Schema(description = "allocationId of the pick list") UUID allocationId,
            @NotNull @Schema(description = "Must be the allocated quantity") Integer quantity,
            @Schema(description = "The scanned unit barcodes of a serialized product, in any order; absent or empty "
                    + "otherwise. Surrounding blanks are ignored, letter case is not")
            List<@NotNull @NoNul String> barcodes) {
    }
}
