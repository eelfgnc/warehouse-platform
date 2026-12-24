package com.wfp.activity.notification;

import com.wfp.activity.common.inbox.IdempotentConsumer;
import com.wfp.activity.common.inbox.IncomingEvent;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code inventory.stock.events} (UC-ACTIVITY-004): adjustments and low stock. The records name only the fields the
 * texts may use, so warehouse and location data of an adjustment cannot reach a text (BR-3, BR-3a).
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockNotificationListener {

    static final String TOPIC = "inventory.stock.events";
    static final String ADJUSTED = "inventory.StockAdjusted.v1";
    static final String LOW_STOCK = "inventory.LowStockDetected.v1";

    private final EventNotifications notifications;
    private final IdempotentConsumer inbox;
    private final NotificationTexts texts;

    @KafkaListener(topics = TOPIC)
    void onMessage(String json) {
        notifications.consume(TOPIC, json, this::draft);
    }

    Optional<NotificationDraft> draft(IncomingEvent event) {
        return switch (event.type()) {
            case ADJUSTED -> Optional.of(adjusted(inbox.data(event, Adjusted.class)));
            case LOW_STOCK -> Optional.of(lowStock(inbox.data(event, LowStock.class)));
            default -> Optional.empty();
        };
    }

    private NotificationDraft adjusted(Adjusted data) {
        Map<String, String> values = new HashMap<>();
        values.put("sku", data.sku());
        values.put("quantityDelta", (data.quantityDelta() > 0 ? "+" : "") + data.quantityDelta());
        values.put("reason", texts.label("reason.stock." + data.reasonCode()));
        boolean noted = data.sellerNote() != null && !data.sellerNote().isBlank();
        if (noted) {
            values.put("sellerNote", data.sellerNote());
        }
        return new NotificationDraft(NotificationType.STOCK_ADJUSTED, noted ? "NOTE" : null,
                Audience.seller(data.sellerId()), data.productId(),
                Payload.instant(data.adjustedAt(), "adjustedAt"), values);
    }

    private static NotificationDraft lowStock(LowStock data) {
        return new NotificationDraft(NotificationType.LOW_STOCK, Audience.seller(data.sellerId()), data.productId(),
                Payload.instant(data.detectedAt(), "detectedAt"),
                Map.of("sku", data.sku(), "totalAvailable", String.valueOf(data.totalAvailable()),
                        "threshold", String.valueOf(data.threshold())));
    }

    /** An unknown reason code is a mapping error (TL-9). */
    enum AdjustmentReason { COUNT_CORRECTION, LOST, FOUND, DAMAGED }

    record Adjusted(UUID sellerId, UUID productId, String sku, int quantityDelta, AdjustmentReason reasonCode,
                    String sellerNote, String adjustedAt) {
        Adjusted {
            Payload.required(sellerId, "sellerId");
            Payload.required(productId, "productId");
            Payload.text(sku, "sku");
            Payload.required(reasonCode, "reasonCode");
        }
    }

    record LowStock(UUID sellerId, UUID productId, String sku, long totalAvailable, long threshold,
                    String detectedAt) {
        LowStock {
            Payload.required(sellerId, "sellerId");
            Payload.required(productId, "productId");
            Payload.text(sku, "sku");
        }
    }
}
