package com.wfp.inbound.shipment.dto;

import com.wfp.inbound.common.validation.NoNul;
import com.wfp.inbound.shipment.RejectionReason;
import com.wfp.inbound.shipment.UnitOutcome;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * UC-INBOUND-009: the result of the inspection. Whether it fits the shipment is checked against the shipment itself.
 */
public record InspectShipmentRequest(
        @NotNull Long version,
        @Schema(description = "Required if anything is rejected: an active QUARANTINE location of the warehouse")
        UUID quarantineLocationId,
        @Schema(description = "Exactly one entry per line of the shipment")
        @NotNull @Size(max = 100) List<@NotNull @Valid Line> lines) {

    @Schema(name = "InspectedLine")
    public record Line(
            @NotNull UUID lineId, @NotNull @Min(0) @Max(100_000) Integer acceptedQuantity,
            @NotNull @Min(0) @Max(100_000) Integer rejectedQuantity,
            @Schema(description = "Why units were rejected; the quantities add up to rejectedQuantity")
            @Size(max = 7) List<@NotNull @Valid Rejection> rejections,
            @Schema(description = "Photos in attachment-service, at most 100 different ones per request")
            @Size(max = 10) List<@NotNull UUID> attachmentIds,
            @Schema(description = "Serialized products only: one per received unit, in the order of labelling. "
                    + "If left out, the accepted units are generated first, then the rejected ones.")
            @Size(max = 2000) List<@NotNull @Valid Unit> units) {

        public Line {
            rejections = rejections == null ? List.of() : rejections;
            attachmentIds = attachmentIds == null ? List.of() : attachmentIds;
        }
    }

    @Schema(name = "InspectedRejection")
    public record Rejection(
            @NotNull RejectionReason reasonCode, @NotNull @Min(1) @Max(100_000) Integer quantity,
            @Schema(description = "Required for OTHER") @Size(max = 1000) @NoNul String note) {

        public Rejection {
            note = note == null || note.isBlank() ? null : note.strip();
        }
    }

    @Schema(name = "InspectedUnit")
    public record Unit(
            @NotNull UnitOutcome outcome, @Size(max = 100) @NoNul String manufacturerSerial,
            @Schema(description = "Rejected units only; one of the line's rejection reasons")
            RejectionReason reasonCode) {

        public Unit {
            manufacturerSerial = manufacturerSerial == null || manufacturerSerial.isBlank()
                    ? null : manufacturerSerial.strip();
        }
    }
}
