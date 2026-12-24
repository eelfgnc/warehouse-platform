package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.inbox.IdempotentConsumer;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * UC-FULFILLMENT-005 and 006. The inbox row, the order change and the outgoing events are one transaction. This is
 * the only listener of the reservation topic: further event types of it are added as cases here.
 */
@Component
@RequiredArgsConstructor
class ReservationListener {

    static final String TOPIC = "inventory.reservation.events";
    static final String RESERVED = "inventory.InventoryReserved.v1";
    static final String FAILED = "inventory.InventoryReservationFailed.v1";

    private final IdempotentConsumer inbox;
    private final ReservationResultService results;

    @KafkaListener(topics = TOPIC)
    void onReservationEvent(String json) {
        inbox.handle(TOPIC, json, event -> {
            switch (event.type()) {
                case RESERVED -> results.reserved(inbox.data(event, ReservationResult.Reserved.class));
                case FAILED -> results.failed(inbox.data(event, ReservationResult.Failed.class));
                default -> { } // not for us (e.g. InventoryReservationReleased): acknowledged
            }
        });
    }
}
