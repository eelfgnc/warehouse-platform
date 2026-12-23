package com.wfp.inbound.shipment.dto;

import jakarta.validation.constraints.NotNull;

/** UC-INBOUND-003. */
public record SubmitShipmentRequest(@NotNull Long version) {
}
