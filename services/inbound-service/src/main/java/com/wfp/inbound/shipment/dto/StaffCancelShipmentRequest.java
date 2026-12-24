package com.wfp.inbound.shipment.dto;

import com.wfp.inbound.common.validation.NoNul;
import com.wfp.inbound.shipment.CancelReasonCode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.Size;

/**
 * UC-INBOUND-005. The code is seller-visible, the note is not (TL-33).
 *
 * @param reason the seller's field: staff who send it are told so, instead of losing the text silently (E6)
 */
public record StaffCancelShipmentRequest(
        @NotNull Long version, @NotNull CancelReasonCode reasonCode,
        @Schema(description = "Staff only: never shown to the seller") @Size(max = 1000) @NoNul String note,
        @Schema(hidden = true) @Null(message = "is not allowed; use reasonCode and note") Object reason) {

    public StaffCancelShipmentRequest {
        note = note == null || note.isBlank() ? null : note.strip();
    }
}
