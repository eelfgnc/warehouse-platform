package com.wfp.inbound.shipment.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;

/** UC-INBOUND-001. A missing list counts as empty, which a draft allows. */
public record CreateShipmentRequest(
        @Size(max = 100) List<@NotNull @Valid ShipmentLineRequest> lines,
        @Size(max = 50) List<@NotNull @Valid ShipmentPackageRequest> packages,
        LocalDate expectedArrivalDate) implements ShipmentContent {

    public CreateShipmentRequest {
        lines = lines == null ? List.of() : lines;
        packages = packages == null ? List.of() : packages;
    }
}
