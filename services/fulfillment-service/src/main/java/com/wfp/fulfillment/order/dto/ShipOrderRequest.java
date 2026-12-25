package com.wfp.fulfillment.order.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.fulfillment.common.validation.NoNul;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * UC-FULFILLMENT-012: carrier and tracking number as free text (BR-2), stored without surrounding blanks. That there
 * is a tracking number is checked by the service, because a missing one has its own error code.
 */
@Schema(name = "ShipOrderRequest")
public record ShipOrderRequest(
        @NotNull @Schema(description = "The current version of the order") Long version,
        @NotBlank @Size(max = 100) @NoNul String carrier,
        @Schema(requiredMode = REQUIRED) @Size(max = 100) @NoNul String trackingNumber) {

    /** The length limit counts what is stored, so the blanks are removed first; a blank value is no value. */
    public ShipOrderRequest {
        carrier = Texts.stripToNull(carrier);
        trackingNumber = Texts.stripToNull(trackingNumber);
    }
}
