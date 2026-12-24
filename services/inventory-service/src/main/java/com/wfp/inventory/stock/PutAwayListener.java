package com.wfp.inventory.stock;

import com.wfp.inventory.common.inbox.IdempotentConsumer;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** UC-INVENTORY-013. The inbox row and the stock changes are one transaction. */
@Component
@RequiredArgsConstructor
class PutAwayListener {

    static final String TOPIC = "inbound.inbound-shipment.events";
    static final String TYPE = "inbound.InboundPutAwayRecorded.v1";

    private final IdempotentConsumer inbox;
    private final PutAwayService putAway;

    @KafkaListener(topics = TOPIC)
    void onShipmentEvent(String json) {
        inbox.handle(TOPIC, json, TYPE, PutAwayRecorded.class, (event, data) -> putAway.apply(data));
    }
}
