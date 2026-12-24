package com.wfp.fulfillment.order.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.fulfillment.order.OrderStatus;
import com.wfp.fulfillment.order.OrderType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** A row of the staff's order list (UC-FULFILLMENT-009). Of the recipient only the country (BR-4). */
public record StaffFulfillmentOrderSummaryResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String orderNumber,
        @Schema(requiredMode = REQUIRED) OrderType type, @Schema(requiredMode = REQUIRED) OrderStatus status,
        @Schema(requiredMode = REQUIRED) UUID sellerId,
        @Schema(description = "Absent until the stock is reserved") UUID warehouseId,
        String externalOrderReference, @Schema(requiredMode = REQUIRED) int lineCount,
        @Schema(requiredMode = REQUIRED) int totalQuantity, @Schema(requiredMode = REQUIRED) Recipient recipient,
        @Schema(requiredMode = REQUIRED) Instant createdAt, Instant readyForPickingAt,
        @Schema(requiredMode = REQUIRED) Instant updatedAt, @Schema(requiredMode = REQUIRED) long version) {

    @Schema(name = "StaffOrderSummaryRecipient")
    public record Recipient(@Schema(requiredMode = REQUIRED) String country) {
    }
}
