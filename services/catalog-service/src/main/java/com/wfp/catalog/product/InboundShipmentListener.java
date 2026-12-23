package com.wfp.catalog.product;

import com.wfp.catalog.common.inbox.IdempotentConsumer;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** UC-CATALOG-005: a submitted inbound shipment locks the tracking mode of its products. */
@Component
class InboundShipmentListener {

    private final IdempotentConsumer inbox;
    private final ProductService products;

    InboundShipmentListener(IdempotentConsumer inbox, ProductService products) {
        this.inbox = inbox;
        this.products = products;
    }

    @KafkaListener(topics = InboundShipmentSubmitted.TOPIC)
    void onMessage(String json) {
        inbox.handle(InboundShipmentSubmitted.TOPIC, json, InboundShipmentSubmitted.TYPE,
                InboundShipmentSubmitted.class, (event, shipment) -> products.lockTrackingModes(shipment));
    }
}
