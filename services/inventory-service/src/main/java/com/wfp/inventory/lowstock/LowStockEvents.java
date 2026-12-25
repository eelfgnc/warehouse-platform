package com.wfp.inventory.lowstock;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.wfp.inventory.common.outbox.OutboundEvent;
import com.wfp.inventory.common.outbox.OutboxPublisher;
import com.wfp.inventory.common.util.Timestamps;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The two alert events (architecture/services/events.md), written in the caller's transaction. No warehouse data. */
@Component
@RequiredArgsConstructor
class LowStockEvents {

    static final String TOPIC = "inventory.stock.events";
    static final String DETECTED = "inventory.LowStockDetected.v1";
    static final String RESOLVED = "inventory.LowStockResolved.v1";

    private record Detected(UUID sellerId, UUID productId, String sku, int totalAvailable, int threshold,
                            String detectedAt) {
    }

    /** {@code threshold} is left out when the threshold was removed. */
    private record Resolved(UUID sellerId, UUID productId, String sku, int totalAvailable,
                            @JsonInclude(JsonInclude.Include.NON_NULL) Integer threshold, String resolvedAt) {
    }

    private final OutboxPublisher outbox;

    void detected(UUID sellerId, UUID productId, String sku, int totalAvailable, int threshold, Instant at) {
        publish(sellerId, productId, DETECTED,
                new Detected(sellerId, productId, sku, totalAvailable, threshold, Timestamps.format(at)));
    }

    void resolved(UUID sellerId, UUID productId, String sku, int totalAvailable, Integer threshold, Instant at) {
        publish(sellerId, productId, RESOLVED,
                new Resolved(sellerId, productId, sku, totalAvailable, threshold, Timestamps.format(at)));
    }

    private void publish(UUID sellerId, UUID productId, String type, Object data) {
        String id = productId.toString();
        outbox.publish(new OutboundEvent(TOPIC, id, type, id, sellerId, data));
    }
}
