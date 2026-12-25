package com.wfp.activity.notification;

import com.wfp.activity.common.inbox.IdempotentConsumer;
import com.wfp.activity.common.inbox.IncomingEvent;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** {@code inbound.inbound-shipment.events} (UC-ACTIVITY-004): receipt differences and completion. */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class InboundShipmentNotificationListener {

    static final String TOPIC = "inbound.inbound-shipment.events";
    static final String RECEIVED = "inbound.InboundShipmentReceived.v1";
    static final String COMPLETED = "inbound.InboundShipmentCompleted.v1";

    private final EventNotifications notifications;
    private final IdempotentConsumer inbox;

    @KafkaListener(topics = TOPIC)
    void onMessage(String json) {
        notifications.consume(TOPIC, json, this::draft);
    }

    Optional<NotificationDraft> draft(IncomingEvent event) {
        return switch (event.type()) {
            case RECEIVED -> received(inbox.data(event, Received.class));
            case COMPLETED -> Optional.of(completed(inbox.data(event, Completed.class)));
            default -> Optional.empty();
        };
    }

    /** A1: without a discrepancy there is nothing to tell. */
    private static Optional<NotificationDraft> received(Received data) {
        if (!data.hasDiscrepancy()) {
            return Optional.empty();
        }
        return Optional.of(draft(NotificationType.INBOUND_COUNT_DIFFERENCE, data.sellerId(), data.shipmentId(),
                data.shipmentNumber(), data.receivedAt(), "receivedAt"));
    }

    private static NotificationDraft completed(Completed data) {
        return draft(NotificationType.INBOUND_COMPLETED, data.sellerId(), data.shipmentId(), data.shipmentNumber(),
                data.completedAt(), "completedAt");
    }

    private static NotificationDraft draft(NotificationType type, UUID sellerId, UUID shipmentId,
                                           String shipmentNumber, String time, String timeField) {
        Payload.required(sellerId, "sellerId");
        Payload.required(shipmentId, "shipmentId");
        return new NotificationDraft(type, Audience.seller(sellerId), shipmentId, Payload.instant(time, timeField),
                Map.of("shipmentNumber", Payload.text(shipmentNumber, "shipmentNumber")));
    }

    /** {@code hasDiscrepancy} is a primitive: a missing value is a mapping error. */
    record Received(UUID shipmentId, String shipmentNumber, UUID sellerId, boolean hasDiscrepancy,
                    String receivedAt) {
    }

    record Completed(UUID shipmentId, String shipmentNumber, UUID sellerId, String completedAt) {
    }
}
