package com.wfp.inbound.shipment.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;

/** UC-INBOUND-002: replaces the whole content; a missing list counts as empty. */
public record UpdateShipmentRequest(
        @Size(max = 100) List<@NotNull @Valid ShipmentLineRequest> lines,
        @Size(max = 50) List<@NotNull @Valid ShipmentPackageRequest> packages,
        LocalDate expectedArrivalDate,
        @NotNull Long version) implements ShipmentContent {

    public UpdateShipmentRequest {
        lines = lines == null ? List.of() : lines;
        packages = packages == null ? List.of() : packages;
    }
}
