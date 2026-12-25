package com.wfp.fulfillment.order.dto;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

/**
 * UC-FULFILLMENT-011: the parcel as weighed and measured (BR-2, TL-12) and the optional packing photos. How many
 * photos there are is checked by the service, because it has its own error code.
 */
@Schema(name = "PackOrderRequest")
public record PackOrderRequest(
        @NotNull @Schema(description = "The current version of the order") Long version,
        @NotNull @Min(1) @Max(1_000_000) Integer weightGrams,
        @NotNull @Min(1) @Max(3_000) Integer lengthMm,
        @NotNull @Min(1) @Max(3_000) Integer widthMm,
        @NotNull @Min(1) @Max(3_000) Integer heightMm,
        @ArraySchema(arraySchema = @Schema(description = "At most 10 packing photos of the order's seller, each "
                + "once, in display order"))
        List<@NotNull UUID> attachmentIds) {

    /** No photos and an absent list are the same request. */
    public PackOrderRequest {
        attachmentIds = attachmentIds == null ? List.of() : attachmentIds;
    }
}
