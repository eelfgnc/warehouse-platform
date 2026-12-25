package com.wfp.activity.notification;

import com.wfp.activity.common.inbox.IdempotentConsumer;
import com.wfp.activity.common.inbox.IncomingEvent;
import com.wfp.activity.common.inbox.NonRetryableEventException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code fulfillment.fulfillment-order.events} (UC-ACTIVITY-004): an order is on hold or shipped (standard and
 * return-to-seller orders alike).
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class FulfillmentOrderNotificationListener {

    static final String TOPIC = "fulfillment.fulfillment-order.events";
    static final String PUT_ON_HOLD = "fulfillment.FulfillmentOrderPutOnHold.v1";
    static final String SHIPPED = "fulfillment.FulfillmentOrderShipped.v1";

    private final EventNotifications notifications;
    private final IdempotentConsumer inbox;
    private final NotificationTexts texts;

    @KafkaListener(topics = TOPIC)
    void onMessage(String json) {
        notifications.consume(TOPIC, json, this::draft);
    }

    Optional<NotificationDraft> draft(IncomingEvent event) {
        return switch (event.type()) {
            case PUT_ON_HOLD -> Optional.of(onHold(inbox.data(event, PutOnHold.class)));
            case SHIPPED -> Optional.of(shipped(inbox.data(event, Shipped.class)));
            default -> Optional.empty();
        };
    }

    private NotificationDraft onHold(PutOnHold data) {
        String skus = data.shortages().stream()
                .map(shortage -> Payload.text(Payload.required(shortage, "shortages").sku(), "sku"))
                .distinct().collect(Collectors.joining(", "));
        return new NotificationDraft(NotificationType.FULFILLMENT_ORDER_ON_HOLD, Audience.seller(data.sellerId()),
                data.orderId(), Payload.instant(data.heldAt(), "heldAt"),
                Map.of("orderNumber", data.orderNumber(), "reason", texts.label("reason.hold." + data.reason()),
                        "skus", skus));
    }

    private static NotificationDraft shipped(Shipped data) {
        return new NotificationDraft(NotificationType.FULFILLMENT_ORDER_SHIPPED, Audience.seller(data.sellerId()),
                data.orderId(), Payload.instant(data.shippedAt(), "shippedAt"),
                Map.of("orderNumber", data.orderNumber(), "carrier", data.carrier(),
                        "trackingNumber", data.trackingNumber()));
    }

    /** An unknown hold reason is a mapping error (TL-9). */
    enum HoldReason { INSUFFICIENT_STOCK, PRODUCT_INACTIVE }

    record Shortage(String sku) {
    }

    record PutOnHold(UUID orderId, String orderNumber, UUID sellerId, HoldReason reason, List<Shortage> shortages,
                     String heldAt) {
        PutOnHold {
            Payload.required(orderId, "orderId");
            Payload.text(orderNumber, "orderNumber");
            Payload.required(sellerId, "sellerId");
            Payload.required(reason, "reason");
            if (Payload.required(shortages, "shortages").isEmpty()) {
                throw new NonRetryableEventException("Empty shortages");
            }
        }
    }

    record Shipped(UUID orderId, String orderNumber, UUID sellerId, String carrier, String trackingNumber,
                   String shippedAt) {
        Shipped {
            Payload.required(orderId, "orderId");
            Payload.text(orderNumber, "orderNumber");
            Payload.required(sellerId, "sellerId");
            Payload.text(carrier, "carrier");
            Payload.text(trackingNumber, "trackingNumber");
        }
    }
}
