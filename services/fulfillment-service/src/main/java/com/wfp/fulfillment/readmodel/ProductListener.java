package com.wfp.fulfillment.readmodel;

import com.wfp.fulfillment.common.inbox.IdempotentConsumer;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * UC-FULFILLMENT-013: every event carries the full snapshot. Errors follow TL-9: a payload that cannot be mapped (for
 * example without {@code version}) is dead-lettered at once, anything else is retried first.
 */
@Component
@RequiredArgsConstructor
class ProductListener {

    static final String TOPIC = "catalog.product.events";

    private final IdempotentConsumer inbox;
    private final ProductSummaryStore store;

    @KafkaListener(topics = TOPIC)
    void onProduct(String json) {
        inbox.handle(TOPIC, json, event -> {
            switch (event.type()) {
                case "catalog.ProductCreated.v1", "catalog.ProductUpdated.v1", "catalog.ProductDeactivated.v1",
                     "catalog.ProductReactivated.v1" -> store.save(inbox.data(event, ProductSnapshot.class));
                default -> { } // not for us: acknowledged
            }
        });
    }
}
