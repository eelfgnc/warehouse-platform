package com.wfp.fulfillment.order.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.fulfillment.order.FulfillmentOrder;
import com.wfp.fulfillment.order.OrderStatus;
import com.wfp.fulfillment.order.OrderType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The staff view of one order (UC-FULFILLMENT-009): the seller view plus warehouse, pick list, the staff who did the
 * steps and the staff-only cancellation note. So far it carries what a cancelled order can have; the parcel and the
 * actors of the later steps come with their use cases.
 */
@Schema(name = "StaffFulfillmentOrderResponse")
public record StaffFulfillmentOrderResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String orderNumber,
        @Schema(requiredMode = REQUIRED) OrderType type, @Schema(requiredMode = REQUIRED) OrderStatus status,
        String externalOrderReference, String salesChannel, @Schema(requiredMode = REQUIRED) Recipient recipient,
        @Schema(requiredMode = REQUIRED) List<FulfillmentOrderResponse.Line> lines,
        String holdReason, List<HoldShortage> holdShortages, Instant heldAt, Integer reservationAttempts,
        Instant readyForPickingAt, Instant pickingStartedAt, Instant pickedAt, Instant packedAt, Instant shippedAt,
        @Schema(requiredMode = REQUIRED) List<UUID> packingAttachmentIds, String carrier, String trackingNumber,
        Instant cancelledAt, OrderStatus cancelledFromStatus,
        @Schema(description = "The seller's own text") String cancellationReason,
        String cancellationReasonCode, String cancelledByRole,
        @Schema(requiredMode = REQUIRED) Instant createdAt, @Schema(requiredMode = REQUIRED) Instant updatedAt,
        @Schema(requiredMode = REQUIRED) long version,
        @Schema(description = "Absent until the stock is reserved") UUID warehouseId,
        @Schema(description = "Absent until the stock is reserved") UUID reservationId,
        @Schema(requiredMode = REQUIRED, description = "Empty until the stock is reserved") List<PickAllocation> pickList,
        UUID pickingTaskId,
        @Schema(description = "Staff user ID") UUID pickingStartedBy,
        @Schema(description = "User ID of the canceller, seller or staff") UUID cancelledBy,
        @Schema(description = "Staff only: never shown to the seller") String cancellationNote) {

    /** The shared fields follow the rules of the seller view, so they are taken from it. */
    public static StaffFulfillmentOrderResponse from(FulfillmentOrderResponse s, FulfillmentOrder o,
                                                     List<PickAllocation> pickList) {
        return new StaffFulfillmentOrderResponse(s.id(), s.orderNumber(), s.type(), s.status(),
                s.externalOrderReference(), s.salesChannel(), s.recipient(), s.lines(), s.holdReason(),
                s.holdShortages(), s.heldAt(), s.reservationAttempts(), s.readyForPickingAt(), s.pickingStartedAt(),
                s.pickedAt(), s.packedAt(), s.shippedAt(), s.packingAttachmentIds(), s.carrier(), s.trackingNumber(),
                s.cancelledAt(), s.cancelledFromStatus(), s.cancellationReason(), s.cancellationReasonCode(),
                s.cancelledByRole(), s.createdAt(), s.updatedAt(), s.version(), o.getWarehouseId(),
                o.getReservationId(), pickList, o.getPickingTaskId(), o.getPickingStartedBy(), o.getCancelledBy(),
                o.getCancellationNote());
    }
}
