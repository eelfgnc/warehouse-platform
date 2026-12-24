package com.wfp.fulfillment.order.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.fulfillment.order.OrderStatus;
import com.wfp.fulfillment.order.OrderType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** A row of the seller's order list. Of the recipient only name and country (decision of issue #96). */
public record FulfillmentOrderSummaryResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String orderNumber,
        @Schema(requiredMode = REQUIRED) OrderType type, @Schema(requiredMode = REQUIRED) OrderStatus status,
        String externalOrderReference, String salesChannel,
        @Schema(requiredMode = REQUIRED) Recipient recipient, @Schema(requiredMode = REQUIRED) int lineCount,
        @Schema(requiredMode = REQUIRED) Instant createdAt, @Schema(requiredMode = REQUIRED) Instant updatedAt,
        @Schema(requiredMode = REQUIRED) long version) {

    @Schema(name = "OrderSummaryRecipient")
    public record Recipient(@Schema(requiredMode = REQUIRED) String name,
                            @Schema(requiredMode = REQUIRED) String country) {
    }
}
