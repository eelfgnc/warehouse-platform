package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.audit.AuditEventPublisher;
import com.wfp.fulfillment.common.outbox.OutboundEvent;
import com.wfp.fulfillment.common.outbox.OutboxPublisher;
import com.wfp.fulfillment.common.util.Timestamps;
import java.util.LinkedHashMap;
import java.util.Map;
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

    private final OutboxPublisher outbox;
    private final AuditEventPublisher audit;

    void created(FulfillmentOrder o) {
        String id = o.getId().toString();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderId", id);
        data.put("orderNumber", o.getOrderNumber());
        data.put("sellerId", o.getSellerId().toString());
        data.put("orderType", o.getType().name());
        putIfPresent(data, "externalOrderReference", o.getExternalOrderReference());
        putIfPresent(data, "salesChannel", o.getSalesChannel());
        data.put("lines", o.getLines().stream().map(OrderEvents::line).toList());
        data.put("recipientCountry", o.getRecipient().getCountry());
        data.put("createdAt", Timestamps.format(o.getCreatedAt()));
        outbox.publish(new OutboundEvent(TOPIC, id, CREATED, id, o.getSellerId(), data));

        audit.record("FULFILLMENT_ORDER_CREATED", "FULFILLMENT_ORDER", o.getId(), o.getSellerId(),
                Map.of("orderNumber", o.getOrderNumber(), "lineCount", o.getLines().size(),
                        "recipientCountry", o.getRecipient().getCountry()));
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
