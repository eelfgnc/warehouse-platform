package com.wfp.fulfillment.order.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** UC-FULFILLMENT-004: the retry is based on this version of the order. */
public record RetryReservationRequest(
        @NotNull @Schema(description = "The current version of the order") Long version) {
}
