package com.wfp.inbound.shipment.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record ShipmentLineRequest(@NotNull UUID productId, @NotNull @Min(1) @Max(100_000) Integer expectedQuantity) {
}
