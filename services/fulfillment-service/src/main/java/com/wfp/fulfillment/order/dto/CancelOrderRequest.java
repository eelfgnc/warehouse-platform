package com.wfp.fulfillment.order.dto;

import com.wfp.fulfillment.common.validation.NoNul;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** UC-FULFILLMENT-003, seller path: the reason is optional and in the seller's own words (BR-6). */
@Schema(name = "CancelFulfillmentOrderRequest")
public record CancelOrderRequest(
        @NotNull @Schema(description = "The current version of the order") Long version,
        @Size(max = 1000) @NoNul String reason) {

    public CancelOrderRequest {
        reason = Texts.stripToNull(reason);
    }
}
