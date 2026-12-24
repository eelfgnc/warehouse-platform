package com.wfp.inbound.shipment.dto;

import com.wfp.inbound.shipment.PackageFlag;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * UC-INBOUND-008: what physically arrived. Whether the lines and packages are those of the shipment is checked against
 * the shipment itself.
 */
public record ReceiveShipmentRequest(
        @NotNull Long version,
        @Schema(description = "Exactly one entry per line of the shipment")
        @NotNull @Size(max = 100) List<@NotNull @Valid Line> lines,
        @Schema(description = "Informational: not compared with the flags or the announced packages")
        @NotNull @Min(0) Integer packagesReceivedCount,
        @Schema(description = "Optional, at most one entry per package")
        @Size(max = 50) List<@NotNull @Valid Package> packageFlags) {

    public ReceiveShipmentRequest {
        packageFlags = packageFlags == null ? List.of() : packageFlags;
    }

    @Schema(name = "ReceivedLine")
    public record Line(@NotNull UUID lineId, @NotNull @Min(0) @Max(100_000) Integer receivedQuantity) {
    }

    @Schema(name = "ReceivedPackageFlags")
    public record Package(@NotNull UUID packageId, @NotNull List<@NotNull PackageFlag> flags) {
    }
}
