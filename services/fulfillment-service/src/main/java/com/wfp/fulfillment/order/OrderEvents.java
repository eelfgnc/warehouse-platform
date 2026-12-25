package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.audit.AuditEventPublisher;
import com.wfp.fulfillment.common.outbox.OutboundEvent;
import com.wfp.fulfillment.common.outbox.OutboxPublisher;
import com.wfp.fulfillment.common.util.Timestamps;
import com.wfp.fulfillment.order.ReservationResult.Allocation;
import com.wfp.fulfillment.order.dto.HoldShortage;
import com.wfp.fulfillment.order.dto.PickAllocation;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Events and audit entries of an order (architecture/services/events.md), written in the caller's transaction. Of the
 * recipient only the country may appear (BR-12).
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class OrderEvents {

    static final String TOPIC = "fulfillment.fulfillment-order.events";
    static final String CREATED = "fulfillment.FulfillmentOrderCreated.v1";
    static final String RETRIED = "fulfillment.FulfillmentOrderReservationRetried.v1";
    static final String PUT_ON_HOLD = "fulfillment.FulfillmentOrderPutOnHold.v1";
    static final String READY_FOR_PICKING = "fulfillment.FulfillmentOrderReadyForPicking.v1";
    static final String PICKED = "fulfillment.FulfillmentOrderPicked.v1";
    static final String PACKED = "fulfillment.FulfillmentOrderPacked.v1";
    static final String SHIPPED = "fulfillment.FulfillmentOrderShipped.v1";
    static final String CANCELLED = "fulfillment.FulfillmentOrderCancelled.v1";
    private static final String RESOURCE = "FULFILLMENT_ORDER";

    private final OutboxPublisher outbox;
    private final AuditEventPublisher audit;

    void created(FulfillmentOrder o) {
        publish(o, CREATED, orderPlaced(o));

        audit.record("FULFILLMENT_ORDER_CREATED", RESOURCE, o.getId(), o.getSellerId(),
                Map.of("orderNumber", o.getOrderNumber(), "lineCount", o.getLines().size(),
                        "recipientCountry", o.getRecipient().getCountry()));
    }

    /**
     * A return-to-seller order is created ready for picking, so both events go out at once. A system action with an
     * audit entry of its own (UC-FULFILLMENT-007).
     */
    void returnCreated(FulfillmentOrder o, List<Allocation> pickList, String lotNumber, String decidedByUserId) {
        publish(o, CREATED, orderPlaced(o));
        readyForPicking(o, pickList);

        audit.recordAsSystem("RETURN_TO_SELLER_ORDER_CREATED", RESOURCE, o.getId(), o.getSellerId(),
                o.getWarehouseId(), Map.of("orderNumber", o.getOrderNumber(),
                        "quarantineLotId", o.getQuarantineLotId().toString(), "lotNumber", lotNumber,
                        "decidedByUserId", decidedByUserId));
    }

    /** The same data as on creation, so inventory can reserve again, plus which attempt this is. */
    void retried(FulfillmentOrder o, UUID userId, Instant at) {
        Map<String, Object> data = orderPlaced(o);
        data.put("attempt", o.getReservationAttempts());
        data.put("retriedByUserId", userId.toString());
        data.put("retriedAt", Timestamps.format(at));
        publish(o, RETRIED, data);

        audit.record("RESERVATION_RETRIED", RESOURCE, o.getId(), o.getSellerId(),
                Map.of("orderNumber", o.getOrderNumber(), "attempt", o.getReservationAttempts()));
    }

    void putOnHold(FulfillmentOrder o, List<HoldShortage> shortages) {
        Map<String, Object> data = common(o);
        data.put("reason", o.getHoldReason());
        data.put("shortages", shortages);
        data.put("heldAt", Timestamps.format(o.getHeldAt()));
        publish(o, PUT_ON_HOLD, data);

        audit.recordAsSystem("FULFILLMENT_ORDER_PUT_ON_HOLD", RESOURCE, o.getId(), o.getSellerId(),
                Map.of("orderNumber", o.getOrderNumber(), "reason", o.getHoldReason()));
    }

    /** No audit entry: inventory records the reservation (UC-FULFILLMENT-005 BR-5). */
    void readyForPicking(FulfillmentOrder o, List<Allocation> pickList) {
        Map<String, Object> data = common(o);
        data.put("pickList", pickList);
        data.put("readyAt", Timestamps.format(o.getReadyForPickingAt()));
        publish(o, READY_FOR_PICKING, data);
    }

    /**
     * A confirmed pick equals the pick list (UC-FULFILLMENT-010 BR-3), so what was picked is taken from it, not from
     * the request. The audit details count the order lines, not the allocations.
     */
    void picked(FulfillmentOrder o, List<PickAllocation> pickList) {
        Map<String, Object> data = common(o);
        data.put("picked", pickList.stream().map(OrderEvents::picked).toList());
        data.put("pickedByUserId", o.getPickedBy().toString());
        data.put("pickedAt", Timestamps.format(o.getPickedAt()));
        publish(o, PICKED, data);

        audit.record("ORDER_PICKED", RESOURCE, o.getId(), o.getSellerId(), o.getWarehouseId(),
                Map.of("orderNumber", o.getOrderNumber(), "lineCount", o.getLines().size(),
                        "totalQuantity", o.getLines().stream().mapToLong(FulfillmentOrderLine::getQuantity).sum()));
    }

    /** All serialized units of the order are in its one parcel (BR-1); the photos in their order. */
    void packed(FulfillmentOrder o, List<PickAllocation> pickList, List<UUID> attachmentIds) {
        Map<String, Object> parcel = new LinkedHashMap<>();
        parcel.put("weightGrams", o.getParcelWeightGrams());
        parcel.put("lengthMm", o.getParcelLengthMm());
        parcel.put("widthMm", o.getParcelWidthMm());
        parcel.put("heightMm", o.getParcelHeightMm());

        Map<String, Object> data = common(o);
        data.put("unitIds", unitIds(pickList));
        data.put("parcel", parcel);
        data.put("attachmentIds", attachmentIds.stream().map(UUID::toString).toList());
        data.put("packedByUserId", o.getPackedBy().toString());
        data.put("packedAt", Timestamps.format(o.getPackedAt()));
        publish(o, PACKED, data);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("orderNumber", o.getOrderNumber());
        details.putAll(parcel);
        details.put("photoCount", attachmentIds.size());
        audit.record("ORDER_PACKED", RESOURCE, o.getId(), o.getSellerId(), o.getWarehouseId(), details);
    }

    /**
     * The serialized units are those of the pick list, as for packing: all of them are in the one parcel. The
     * recipient is not part of the event.
     */
    void shipped(FulfillmentOrder o, List<PickAllocation> pickList) {
        Map<String, Object> data = common(o);
        data.put("carrier", o.getCarrier());
        data.put("trackingNumber", o.getTrackingNumber());
        data.put("unitIds", unitIds(pickList));
        data.put("lines", o.getLines().stream()
                .map(l -> Map.of("productId", l.getProductId().toString(), "quantity", l.getQuantity())).toList());
        data.put("shippedByUserId", o.getShippedBy().toString());
        data.put("shippedAt", Timestamps.format(o.getShippedAt()));
        publish(o, SHIPPED, data);

        audit.record("ORDER_SHIPPED", RESOURCE, o.getId(), o.getSellerId(), o.getWarehouseId(),
                Map.of("orderNumber", o.getOrderNumber(), "carrier", o.getCarrier(),
                        "trackingNumber", o.getTrackingNumber()));
    }

    /** Audit only: there is no business event for a correction (UC-FULFILLMENT-014 BR-5). */
    void trackingCorrected(FulfillmentOrder o, String oldCarrier, String oldTrackingNumber) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("orderNumber", o.getOrderNumber());
        details.put("oldCarrier", oldCarrier);
        details.put("newCarrier", o.getCarrier());
        details.put("oldTrackingNumber", oldTrackingNumber);
        details.put("newTrackingNumber", o.getTrackingNumber());
        audit.record("ORDER_TRACKING_CORRECTED", RESOURCE, o.getId(), o.getSellerId(), o.getWarehouseId(), details);
    }

    /** The staff-only note goes into the audit details, which sellers never see, and not into the event (TL-33). */
    void cancelled(FulfillmentOrder o) {
        Map<String, Object> data = common(o);
        data.put("previousStatus", o.getCancelledFromStatus().name());
        putIfPresent(data, "reason", o.getCancellationReason());
        putIfPresent(data, "reasonCode", o.getCancellationReasonCode());
        data.put("cancelledByUserId", o.getCancelledBy().toString());
        data.put("cancelledAt", Timestamps.format(o.getCancelledAt()));
        publish(o, CANCELLED, data);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("orderNumber", o.getOrderNumber());
        details.put("previousStatus", o.getCancelledFromStatus().name());
        putIfPresent(details, "reason", o.getCancellationReason());
        putIfPresent(details, "reasonCode", o.getCancellationReasonCode());
        putIfPresent(details, "note", o.getCancellationNote());
        audit.record("FULFILLMENT_ORDER_CANCELLED", RESOURCE, o.getId(), o.getSellerId(), o.getWarehouseId(), details);
    }

    private static List<String> unitIds(List<PickAllocation> pickList) {
        return pickList.stream().flatMap(allocation -> allocation.units().stream())
                .map(unit -> unit.unitId().toString()).toList();
    }

    private void publish(FulfillmentOrder o, String type, Map<String, Object> data) {
        String id = o.getId().toString();
        outbox.publish(new OutboundEvent(TOPIC, id, type, id, o.getSellerId(), data));
    }

    /** The common fields of the order events (events.md). */
    private static Map<String, Object> common(FulfillmentOrder o) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderId", o.getId().toString());
        data.put("orderNumber", o.getOrderNumber());
        data.put("sellerId", o.getSellerId().toString());
        data.put("orderType", o.getType().name());
        putIfPresent(data, "quarantineLotId",
                o.getQuarantineLotId() == null ? null : o.getQuarantineLotId().toString());
        putIfPresent(data, "warehouseId", o.getWarehouseId() == null ? null : o.getWarehouseId().toString());
        return data;
    }

    private static Map<String, Object> orderPlaced(FulfillmentOrder o) {
        Map<String, Object> data = common(o);
        putIfPresent(data, "externalOrderReference", o.getExternalOrderReference());
        putIfPresent(data, "salesChannel", o.getSalesChannel());
        data.put("lines", o.getLines().stream().map(OrderEvents::line).toList());
        data.put("recipientCountry", o.getRecipient().getCountry());
        data.put("createdAt", Timestamps.format(o.getCreatedAt()));
        return data;
    }

    private static Map<String, Object> picked(PickAllocation allocation) {
        Map<String, Object> picked = new LinkedHashMap<>();
        picked.put("productId", allocation.productId().toString());
        picked.put("locationId", allocation.locationId().toString());
        picked.put("quantity", allocation.quantity());
        picked.put("unitIds", allocation.units().stream().map(unit -> unit.unitId().toString()).toList());
        return picked;
    }

    private static Map<String, Object> line(FulfillmentOrderLine l) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("lineId", l.getId().toString());
        line.put("productId", l.getProductId().toString());
        line.put("sku", l.getSku());
        line.put("trackingMode", l.getTrackingMode().name());
        line.put("quantity", l.getQuantity());
        return line;
    }

    private static void putIfPresent(Map<String, Object> target, String key, Object value) {
        if (value != null) {
            target.put(key, value);
        }
    }
}
