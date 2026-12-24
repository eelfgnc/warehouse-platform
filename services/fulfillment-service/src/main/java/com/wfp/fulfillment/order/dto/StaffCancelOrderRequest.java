package com.wfp.fulfillment.order.dto;

import com.wfp.fulfillment.common.validation.NoNul;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.Size;

/**
 * UC-FULFILLMENT-003, ops path. The seller sees the code only; the note stays with the staff (TL-33). The free-text
 * {@code reason} of the seller path is refused, so that no staff text can end up where the seller reads it.
 */
@Schema(name = "StaffCancelFulfillmentOrderRequest")
public record StaffCancelOrderRequest(
        @NotNull @Schema(description = "The current version of the order") Long version,
        @NotNull CancellationReasonCode reasonCode,
        @Schema(description = "Staff only: never shown to the seller") @Size(max = 1000) @NoNul String note,
        @Schema(hidden = true) @Null(message = "is not allowed; use reasonCode and note") Object reason) {

    public StaffCancelOrderRequest {
        note = Texts.stripToNull(note);
    }
}
