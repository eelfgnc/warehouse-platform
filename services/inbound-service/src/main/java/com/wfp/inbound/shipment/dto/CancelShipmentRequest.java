package com.wfp.inbound.shipment.dto;

import com.wfp.inbound.common.validation.NoNul;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** UC-INBOUND-004: the reason is the seller's own text and optional (PO-4). */
public record CancelShipmentRequest(@NotNull Long version, @Size(max = 1000) @NoNul String reason) {

    public CancelShipmentRequest {
        reason = reason == null || reason.isBlank() ? null : reason.strip();
    }
}
