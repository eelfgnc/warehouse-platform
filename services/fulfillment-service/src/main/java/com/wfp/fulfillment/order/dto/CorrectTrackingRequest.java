package com.wfp.fulfillment.order.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.fulfillment.common.validation.NoNul;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * UC-FULFILLMENT-014: both values, under the same field rules as for shipping (BR-3, {@link ShipOrderRequest}). That
 * there is a tracking number is checked by the service, because a missing one has its own error code.
 */
@Schema(name = "CorrectTrackingRequest")
public record CorrectTrackingRequest(
        @NotNull @Schema(description = "The current version of the order") Long version,
        @NotBlank @Size(max = 100) @NoNul String carrier,
        @Schema(requiredMode = REQUIRED) @Size(max = 100) @NoNul String trackingNumber) {

    /** The length limit counts what is stored, so the blanks are removed first; a blank value is no value. */
    public CorrectTrackingRequest {
        carrier = Texts.stripToNull(carrier);
        trackingNumber = Texts.stripToNull(trackingNumber);
    }
}
