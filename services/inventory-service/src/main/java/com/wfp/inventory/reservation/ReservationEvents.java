package com.wfp.inventory.reservation;

import com.wfp.inventory.availability.dto.AvailabilityCheckResponse.Shortage;
import com.wfp.inventory.common.audit.AuditEventPublisher;
import com.wfp.inventory.common.outbox.OutboundEvent;
import com.wfp.inventory.common.outbox.OutboxPublisher;
import com.wfp.inventory.common.util.Timestamps;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Events and audit entries of a reservation attempt and of a release (architecture/services/events.md), written in the
 * caller's transaction. The failure event names no warehouse (BR-7). All audit actions are recorded on the order (issue
 * #104, UC-INVENTORY-014 OD-2).
 */
@Component
@RequiredArgsConstructor
class ReservationEvents {

    static final String TOPIC = "inventory.reservation.events";
    static final String RESERVED = "inventory.InventoryReserved.v1";
    static final String FAILED = "inventory.InventoryReservationFailed.v1";
    static final String RELEASED = "inventory.InventoryReservationReleased.v1";
    private static final String RELEASE_REASON = "ORDER_CANCELLED";
    private static final String RESOURCE = "FULFILLMENT_ORDER";

    record Unit(UUID unitId, String barcode, String manufacturerSerial) {
    }

    record Allocation(UUID productId, String sku, UUID locationId, String locationCode, int quantity,
                      List<Unit> units) {
    }

    private record Reserved(UUID reservationId, UUID fulfillmentOrderId, UUID sellerId, UUID warehouseId,
                            List<Allocation> allocations, String reservedAt) {
    }

    private record Failed(UUID fulfillmentOrderId, UUID sellerId, FailureReason reason, List<Shortage> shortages,
                          String failedAt) {
    }

    private record Released(UUID reservationId, UUID fulfillmentOrderId, UUID sellerId, UUID warehouseId,
                            String reason, String releasedAt) {
    }

    enum FailureReason {
        INSUFFICIENT_STOCK,
        PRODUCT_INACTIVE
    }

    private final OutboxPublisher outbox;
    private final AuditEventPublisher audit;

    void reserved(UUID reservationId, OrderToReserve order, UUID warehouseId, List<Allocation> allocations,
                  int attemptNo, Instant at) {
        publish(order.orderId(), order.sellerId(), RESERVED, new Reserved(reservationId, order.orderId(), order.sellerId(), warehouseId,
                allocations, Timestamps.format(at)));
        audit.recordAsSystem("INVENTORY_RESERVED", RESOURCE, order.orderId(), order.sellerId(), warehouseId,
                details(order, attemptNo, null));
    }

    void failed(OrderToReserve order, FailureReason reason, List<Shortage> shortages, int attemptNo, Instant at) {
        publish(order.orderId(), order.sellerId(), FAILED, new Failed(order.orderId(), order.sellerId(), reason, shortages,
                Timestamps.format(at)));
        audit.recordAsSystem("RESERVATION_FAILED", RESOURCE, order.orderId(), order.sellerId(),
                details(order, attemptNo, reason));
    }

    void released(UUID reservationId, UUID orderId, UUID sellerId, UUID warehouseId, Instant at) {
        publish(orderId, sellerId, RELEASED, new Released(reservationId, orderId, sellerId, warehouseId,
                RELEASE_REASON, Timestamps.format(at)));
        audit.recordAsSystem("RESERVATION_RELEASED", RESOURCE, orderId, sellerId, warehouseId,
                Map.of("fulfillmentOrderId", orderId.toString(), "reason", RELEASE_REASON));
    }

    private void publish(UUID orderId, UUID sellerId, String type, Object data) {
        String id = orderId.toString();
        outbox.publish(new OutboundEvent(TOPIC, id, type, id, sellerId, data));
    }

    private static Map<String, Object> details(OrderToReserve order, int attemptNo, FailureReason reason) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("fulfillmentOrderId", order.orderId().toString());
        details.put("attemptNo", attemptNo);
        if (reason != null) {
            details.put("reason", reason.name());
        }
        return details;
    }
}
