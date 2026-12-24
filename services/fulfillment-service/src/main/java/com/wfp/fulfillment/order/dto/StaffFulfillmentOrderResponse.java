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
 * The staff view of one order (UC-FULFILLMENT-009): the seller view plus seller, warehouse, pick list, parcel, the
 * staff who did the steps and the staff-only cancellation note. Of the steps after picking has started, nothing is
 * written yet; their use cases do that.
 */
@Schema(name = "StaffFulfillmentOrderResponse")
public record StaffFulfillmentOrderResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String orderNumber,
        @Schema(requiredMode = REQUIRED) OrderType type, @Schema(requiredMode = REQUIRED) OrderStatus status,
        @Schema(requiredMode = REQUIRED) UUID sellerId,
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
        @Schema(description = "Return-to-seller orders only") UUID quarantineLotId,
        @Schema(requiredMode = REQUIRED, description = "Empty until the stock is reserved") List<PickAllocation> pickList,
        @Schema(description = "Absent until packed") Parcel parcel,
        UUID pickingTaskId,
        @Schema(description = "Staff user ID") UUID pickingStartedBy,
        @Schema(description = "Staff user ID") UUID pickedBy,
        @Schema(description = "Staff user ID") UUID packedBy,
        @Schema(description = "Staff user ID") UUID shippedBy,
        @Schema(description = "User ID of the canceller, seller or staff") UUID cancelledBy,
        @Schema(description = "Staff only: never shown to the seller") String cancellationNote) {

    @Schema(name = "Parcel")
    public record Parcel(
            @Schema(requiredMode = REQUIRED) int weightGrams, @Schema(requiredMode = REQUIRED) int lengthMm,
            @Schema(requiredMode = REQUIRED) int widthMm, @Schema(requiredMode = REQUIRED) int heightMm,
            @Schema(requiredMode = REQUIRED, description = "Packing photos in their order") List<UUID> attachmentIds) {
    }

    /** The shared fields follow the rules of the seller view, so they are taken from it. */
    public static StaffFulfillmentOrderResponse from(FulfillmentOrderResponse s, FulfillmentOrder o,
                                                     List<PickAllocation> pickList) {
        // the database has all four measures or, before packing, none
        Parcel parcel = o.getPackedAt() == null ? null : new Parcel(o.getParcelWeightGrams(),
                o.getParcelLengthMm(), o.getParcelWidthMm(), o.getParcelHeightMm(), s.packingAttachmentIds());
        return new StaffFulfillmentOrderResponse(s.id(), s.orderNumber(), s.type(), s.status(), o.getSellerId(),
                s.externalOrderReference(), s.salesChannel(), s.recipient(), s.lines(), s.holdReason(),
                s.holdShortages(), s.heldAt(), s.reservationAttempts(), s.readyForPickingAt(), s.pickingStartedAt(),
                s.pickedAt(), s.packedAt(), s.shippedAt(), s.packingAttachmentIds(), s.carrier(), s.trackingNumber(),
                s.cancelledAt(), s.cancelledFromStatus(), s.cancellationReason(), s.cancellationReasonCode(),
                s.cancelledByRole(), s.createdAt(), s.updatedAt(), s.version(), o.getWarehouseId(),
                o.getReservationId(), o.getQuarantineLotId(), pickList, parcel, o.getPickingTaskId(),
                o.getPickingStartedBy(), o.getPickedBy(), o.getPackedBy(), o.getShippedBy(), o.getCancelledBy(),
                o.getCancellationNote());
    }
}
