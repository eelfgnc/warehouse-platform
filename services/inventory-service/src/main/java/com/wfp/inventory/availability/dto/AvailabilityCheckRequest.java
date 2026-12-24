package com.wfp.inventory.availability.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * Body of the availability check (UC-INVENTORY-011; limits of TL-12). The country has the same rule as the recipient
 * of an order (UC-FULFILLMENT-001), so a country that fulfillment-service accepts is never refused here.
 */
public record AvailabilityCheckRequest(
        @Schema(description = "Required for ADMIN and SERVICE callers; for a seller it may only repeat the own ID")
        UUID sellerId,
        @Schema(description = "ISO 3166-1 alpha-2; does not change the answer", example = "US")
        @Pattern(regexp = "^[A-Z]{2}$") String recipientCountry,
        @NotNull @Size(min = 1, max = 100) List<@NotNull @Valid Line> lines) {

    @Schema(name = "AvailabilityCheckLine")
    public record Line(
            @NotNull UUID productId,
            @NotNull @Min(1) @Max(100_000) Integer quantity) {
    }
}
