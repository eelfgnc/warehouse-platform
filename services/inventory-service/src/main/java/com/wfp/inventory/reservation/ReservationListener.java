package com.wfp.inventory.reservation;

import com.wfp.inventory.common.inbox.IdempotentConsumer;
import com.wfp.inventory.common.inbox.IncomingEvent;
import com.wfp.inventory.common.inbox.NonRetryableEventException;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * UC-INVENTORY-014 to UC-INVENTORY-017. The inbox row, the stock changes and the outgoing events are one transaction.
 * This is the only listener of the order topic: further order events are added as cases here, because a second listener
 * in the same consumer group would take over some of the partitions.
 */
@Component
@RequiredArgsConstructor
class ReservationListener {

    static final String TOPIC = "fulfillment.fulfillment-order.events";
    static final String CREATED = "fulfillment.FulfillmentOrderCreated.v1";
    static final String RETRIED = "fulfillment.FulfillmentOrderReservationRetried.v1";
    static final String CANCELLED = "fulfillment.FulfillmentOrderCancelled.v1";
    static final String PICKED = "fulfillment.FulfillmentOrderPicked.v1";
    static final String PACKED = "fulfillment.FulfillmentOrderPacked.v1";
    static final String SHIPPED = "fulfillment.FulfillmentOrderShipped.v1";

    private final IdempotentConsumer inbox;
    private final ReservationService reservations;
    private final ReleaseService releases;
    private final PickService picks;
    private final UnitTrackingService tracking;

    @KafkaListener(topics = TOPIC)
    void onOrderEvent(String json) {
        inbox.handle(TOPIC, json, event -> {
            switch (event.type()) {
                case CREATED -> reservations.reserve(order(event), 1, event.id());
                case RETRIED -> {
                    OrderToReserve order = order(event);
                    if (order.attempt() == null || order.attempt() < 1) {
                        throw new NonRetryableEventException("Retry event " + event.id() + " has no valid attempt");
                    }
                    reservations.reserve(order, order.attempt(), event.id());
                }
                case CANCELLED -> releases.release(inbox.data(event, CancelledOrder.class));
                case PICKED -> picks.consume(inbox.data(event, OrderPicked.class));
                case PACKED -> tracking.packed(inbox.data(event, OrderPacked.class));
                case SHIPPED -> tracking.shipped(inbox.data(event, OrderShipped.class));
                default -> { } // not for us: acknowledged
            }
        });
    }

    private OrderToReserve order(IncomingEvent event) {
        return inbox.data(event, OrderToReserve.class);
    }
}
