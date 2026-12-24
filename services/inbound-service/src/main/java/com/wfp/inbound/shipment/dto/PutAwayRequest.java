package com.wfp.inbound.shipment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** UC-INBOUND-010: what was placed where. Whether it fits the shipment is checked against the shipment itself. */
public record PutAwayRequest(
        @Schema(description = "Optional; if sent, it must be the current version") Long version,
        @Schema(description = "Each line and location only once") @NotEmpty List<@NotNull @Valid Item> items) {

    @Schema(name = "PutAwayItem")
    public record Item(
            @NotNull UUID lineId,
            @Schema(description = "An active STORAGE location of the shipment's warehouse") @NotNull UUID locationId,
            @Schema(description = "Required for a QUANTITY line; for a SERIALIZED line left out or the number of "
                    + "barcodes") @Min(1) Integer quantity,
            @Schema(description = "SERIALIZED lines only: the barcodes of the placed units")
            @Size(max = 2000) List<@NotNull String> unitBarcodes) {

        public Item {
            // BR-9: surrounding whitespace does not count; a null stays for @NotNull
            unitBarcodes = unitBarcodes == null ? List.of()
                    : unitBarcodes.stream().map(b -> b == null ? null : b.strip()).toList();
        }
    }
}
