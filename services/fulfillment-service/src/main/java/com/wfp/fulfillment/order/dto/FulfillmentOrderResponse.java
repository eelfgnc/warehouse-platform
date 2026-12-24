package com.wfp.fulfillment.order.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.fulfillment.order.FulfillmentOrder;
import com.wfp.fulfillment.order.FulfillmentOrderLine;
import com.wfp.fulfillment.order.OrderRecipient;
import com.wfp.fulfillment.order.OrderStatus;
import com.wfp.fulfillment.order.OrderType;
import com.wfp.fulfillment.readmodel.TrackingMode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The seller view of one order (UC-FULFILLMENT-002). It never contains a warehouse, a location, a unit barcode or a
 * staff user (BR-1).
 */
public record FulfillmentOrderResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String orderNumber,
        @Schema(requiredMode = REQUIRED) OrderType type, @Schema(requiredMode = REQUIRED) OrderStatus status,
        String externalOrderReference, String salesChannel, @Schema(requiredMode = REQUIRED) Recipient recipient,
        @Schema(requiredMode = REQUIRED) List<Line> lines,
        @Schema(description = "Only while ON_HOLD: INSUFFICIENT_STOCK or PRODUCT_INACTIVE") String holdReason,
        @Schema(description = "Only while ON_HOLD") List<HoldShortage> holdShortages,
        @Schema(description = "Only while ON_HOLD") Instant heldAt,
        @Schema(description = "Only while ON_HOLD") Integer reservationAttempts,
        Instant readyForPickingAt, Instant pickingStartedAt, Instant pickedAt, Instant packedAt, Instant shippedAt,
        @Schema(requiredMode = REQUIRED, description = "Packing photos; empty until packed") List<UUID> packingAttachmentIds,
        @Schema(description = "Only once SHIPPED") String carrier,
        @Schema(description = "Only once SHIPPED") String trackingNumber,
        Instant cancelledAt, OrderStatus cancelledFromStatus,
        @Schema(description = "The seller's own text") String cancellationReason,
        @Schema(description = "Set when staff cancelled: ITEM_NOT_FOUND, ITEM_DAMAGED, SELLER_REQUEST, ADDRESS_ISSUE "
                + "or OTHER") String cancellationReasonCode,
        @Schema(description = "SELLER, WAREHOUSE_MANAGER or ADMIN") String cancelledByRole,
        @Schema(requiredMode = REQUIRED) Instant createdAt, @Schema(requiredMode = REQUIRED) Instant updatedAt,
        @Schema(requiredMode = REQUIRED) long version) {

    @Schema(name = "OrderLine")
    public record Line(
            @Schema(requiredMode = REQUIRED) UUID lineId, @Schema(requiredMode = REQUIRED) UUID productId,
            @Schema(requiredMode = REQUIRED) String sku, @Schema(requiredMode = REQUIRED) String productName,
            @Schema(requiredMode = REQUIRED) TrackingMode trackingMode,
            @Schema(requiredMode = REQUIRED) int quantity) {

        static Line from(FulfillmentOrderLine l) {
            return new Line(l.getId(), l.getProductId(), l.getSku(), l.getProductName(), l.getTrackingMode(),
                    l.getQuantity());
        }
    }

    public static FulfillmentOrderResponse from(FulfillmentOrder o, List<HoldShortage> shortages,
                                                List<UUID> packingAttachmentIds) {
        boolean held = o.getStatus() == OrderStatus.ON_HOLD;
        boolean shipped = o.getStatus() == OrderStatus.SHIPPED;
        boolean cancelled = o.getStatus() == OrderStatus.CANCELLED;
        OrderRecipient r = o.getRecipient();
        var recipient = new Recipient(r.getName(), r.getPhone(), r.getEmail(), new Recipient.Address(r.getLine1(),
                r.getLine2(), r.getCity(), r.getPostalCode(), r.getRegion(), r.getCountry()));
        return new FulfillmentOrderResponse(o.getId(), o.getOrderNumber(), o.getType(), o.getStatus(),
                o.getExternalOrderReference(), o.getSalesChannel(), recipient,
                o.getLines().stream().map(Line::from).toList(),
                held ? o.getHoldReason() : null, held ? shortages : null, held ? o.getHeldAt() : null,
                held ? o.getReservationAttempts() : null,
                o.getReadyForPickingAt(), o.getPickingStartedAt(), o.getPickedAt(), o.getPackedAt(), o.getShippedAt(),
                packingAttachmentIds, shipped ? o.getCarrier() : null, shipped ? o.getTrackingNumber() : null,
                cancelled ? o.getCancelledAt() : null, cancelled ? o.getCancelledFromStatus() : null,
                cancelled ? o.getCancellationReason() : null, cancelled ? o.getCancellationReasonCode() : null,
                cancelled ? o.getCancelledByRole() : null, o.getCreatedAt(), o.getUpdatedAt(), o.getVersion());
    }
}
