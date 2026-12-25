package com.wfp.activity.notification;

import com.wfp.activity.common.inbox.IdempotentConsumer;
import com.wfp.activity.common.inbox.IncomingEvent;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code inventory.quarantine-lot.events}: a lot needs a decision, or was disposed of (UC-ACTIVITY-004). A new lot also
 * gets its 14-day reminder, which {@code QuarantineDispositionDecided} cancels without notifying anybody
 * (UC-ACTIVITY-006). The inbox row, the notification and the reminder are one transaction.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class QuarantineLotNotificationListener {

    static final String TOPIC = "inventory.quarantine-lot.events";
    static final String CREATED = "inventory.QuarantineLotCreated.v1";
    static final String DISPOSED = "inventory.QuarantineLotDisposed.v1";
    static final String DECIDED = "inventory.QuarantineDispositionDecided.v1";

    private final EventNotifications notifications;
    private final IdempotentConsumer inbox;
    private final ReminderRepository reminders;
    private final ReminderProperties properties;
    private final Clock clock;

    @KafkaListener(topics = TOPIC)
    void onMessage(String json) {
        inbox.handlePrepared(TOPIC, json, this::handlerOf, (event, handler) -> handler.accept(event));
    }

    /** Empty for another event type: acknowledged without an inbox row. Payloads are checked here, before it. */
    private Optional<Consumer<IncomingEvent>> handlerOf(IncomingEvent event) {
        if (DECIDED.equals(event.type())) {
            Decided data = inbox.data(event, Decided.class);
            return Optional.of(e -> reminders.cancel(data.lotId(), data.sellerId(), e.id(), clock.instant()));
        }
        return draft(event).map(draft -> e -> {
            notifications.store(e, draft);
            if (CREATED.equals(e.type())) {
                // The values of the notification are the seller-safe snapshot the reminder keeps.
                reminders.schedule(draft.linkId(), draft.audience().sellerId(),
                        draft.occurredAt().plus(properties.quarantineDecisionDelay()), draft.values(), e.id(),
                        clock.instant());
            }
        });
    }

    Optional<NotificationDraft> draft(IncomingEvent event) {
        return switch (event.type()) {
            case CREATED -> Optional.of(created(inbox.data(event, Created.class)));
            case DISPOSED -> Optional.of(disposed(inbox.data(event, Disposed.class)));
            default -> Optional.empty();
        };
    }

    private static NotificationDraft created(Created data) {
        Map<String, String> values = lot(data.lotNumber(), data.sku(), data.quantity());
        if (data.sourceType() == SourceType.INSPECTION) {
            values.put("sourceShipmentNumber",
                    Payload.text(data.sourceShipmentNumber(), "sourceShipmentNumber"));
        }
        return new NotificationDraft(NotificationType.QUARANTINE_DECISION_NEEDED, data.sourceType().name(),
                Audience.seller(data.sellerId()), data.lotId(), Payload.instant(data.createdAt(), "createdAt"),
                values);
    }

    private static NotificationDraft disposed(Disposed data) {
        return new NotificationDraft(NotificationType.QUARANTINE_LOT_DISPOSED, Audience.seller(data.sellerId()),
                data.lotId(), Payload.instant(data.disposedAt(), "disposedAt"),
                lot(data.lotNumber(), data.sku(), data.quantity()));
    }

    private static Map<String, String> lot(String lotNumber, String sku, int quantity) {
        Map<String, String> values = new HashMap<>();
        values.put("lotNumber", Payload.text(lotNumber, "lotNumber"));
        values.put("sku", Payload.text(sku, "sku"));
        values.put("quantity", String.valueOf(quantity));
        return values;
    }

    enum SourceType { INSPECTION, ADJUSTMENT }

    record Created(UUID lotId, String lotNumber, UUID sellerId, String sku, int quantity, SourceType sourceType,
                   String sourceShipmentNumber, String createdAt) {
        Created {
            Payload.required(lotId, "lotId");
            Payload.required(sellerId, "sellerId");
            Payload.required(sourceType, "sourceType");
        }
    }

    /** Any decision cancels (BR-5), so the decision itself is not read. */
    record Decided(UUID lotId, UUID sellerId) {
        Decided {
            Payload.required(lotId, "lotId");
            Payload.required(sellerId, "sellerId");
        }
    }

    record Disposed(UUID lotId, String lotNumber, UUID sellerId, String sku, int quantity, String disposedAt) {
        Disposed {
            Payload.required(lotId, "lotId");
            Payload.required(sellerId, "sellerId");
        }
    }
}
