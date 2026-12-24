package com.wfp.fulfillment.order.dto;

import com.wfp.fulfillment.common.validation.NoNul;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** UC-FULFILLMENT-001. There is no warehouse field: the system chooses the warehouse (BR-2). */
public record CreateOrderRequest(
        @Schema(description = "Marketplace order reference; several orders may have the same")
        @Size(max = 100) @NoNul String externalOrderReference,
        @Schema(description = "Free text", example = "Etsy")
        @Size(max = 100) @NoNul String salesChannel,
        @NotNull @Valid Recipient recipient,
        @NotNull @Size(min = 1, max = 100) List<@NotNull @Valid Line> lines,
        @Schema(description = "Not needed; if sent it must be the caller's own seller ID") UUID sellerId) {

    public CreateOrderRequest {
        externalOrderReference = Texts.stripToNull(externalOrderReference);
        salesChannel = Texts.stripToNull(salesChannel);
    }

    @Schema(name = "CreateOrderLine")
    public record Line(@NotNull UUID productId, @NotNull @Min(1) @Max(100_000) Integer quantity) {
    }
}
