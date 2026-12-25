package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.inbox.IdempotentConsumer;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * UC-FULFILLMENT-007. This is the only listener of the quarantine lot topic. The inbox row, the return order and its
 * events are one transaction. Other event types of the topic are acknowledged without a trace; if one of them is
 * needed, switch to the untyped {@link IdempotentConsumer#handle} and add a case, as {@link ReservationListener} does.
 */
@Component
@RequiredArgsConstructor
class QuarantineLotListener {

    static final String TOPIC = "inventory.quarantine-lot.events";
    static final String DECIDED = "inventory.QuarantineDispositionDecided.v1";

    private final IdempotentConsumer inbox;
    private final ReturnOrderService returns;

    @KafkaListener(topics = TOPIC)
    void onQuarantineLotEvent(String json) {
        inbox.handle(TOPIC, json, DECIDED, QuarantineDisposition.class, (event, data) -> returns.decided(data));
    }
}
