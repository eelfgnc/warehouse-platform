package com.wfp.fulfillment.support;

import com.wfp.fulfillment.common.inbox.IdempotentConsumer;
import com.wfp.fulfillment.common.web.CorrelationContext;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Consumers wired the way later services wire theirs: listener -> inbox -> handler. Test only. */
@Component
public class TestEventListener {

    public static final String TOPIC = "test.inbound.events";
    public static final String TRANSIENT_TOPIC = "test.transient.events";

    public final List<String> handledEventIds = new CopyOnWriteArrayList<>();
    /** traceId seen inside the handler, by event id. */
    public final Map<String, String> traceIds = new ConcurrentHashMap<>();
    /** Deliveries per message payload (to see whether a failing message was retried). */
    public final Map<String, AtomicInteger> deliveries = new ConcurrentHashMap<>();
    private final IdempotentConsumer inbox;

    TestEventListener(IdempotentConsumer inbox) {
        this.inbox = inbox;
    }

    @KafkaListener(topics = TOPIC)
    void onMessage(String json) {
        deliveries.computeIfAbsent(json, k -> new AtomicInteger()).incrementAndGet();
        inbox.handle(TOPIC, json, event -> {
            handledEventIds.add(event.id().toString());
            traceIds.put(event.id().toString(), String.valueOf(MDC.get(CorrelationContext.MDC_TRACE_ID)));
        });
    }

    public static final String MAPPED_TOPIC = "test.mapped.events";

    public static final String SUBMITTED = "inbound.InboundShipmentSubmitted.v1";
    public static final String CANCELLED = "inbound.InboundShipmentCancelled.v1";
    public static final String MULTI_TOPIC = "test.multi.events";
    /** Types seen by the multi-type listener, as "type:handled". */
    public final List<String> multiHandled = new CopyOnWriteArrayList<>();

    /** Required fields are checked in the compact constructor (README pattern). */
    public record ShipmentData(java.util.List<Line> lines) {
        public ShipmentData {
            java.util.Objects.requireNonNull(lines, "lines");
        }

        public record Line(java.util.UUID productId, Mode trackingMode) {
        }
    }

    public enum Mode { QUANTITY, SERIALIZED }

    /** A handler that maps data with the typed overload and no try/catch of its own. */
    @KafkaListener(topics = MAPPED_TOPIC)
    void onMapped(String json) {
        deliveries.computeIfAbsent(json, k -> new AtomicInteger()).incrementAndGet();
        inbox.handle(MAPPED_TOPIC, json, SUBMITTED, ShipmentData.class,
                (event, data) -> handledEventIds.add(event.id().toString()));
    }

    public record CancelData(String reason) {
    }

    /** A consumer of several event types on one topic: one handle call, a switch per type. */
    @KafkaListener(topics = MULTI_TOPIC)
    void onMulti(String json) {
        inbox.handle(MULTI_TOPIC, json, event -> {
            switch (event.type()) {
                case SUBMITTED -> multiHandled.add(SUBMITTED + ":" + inbox.data(event, ShipmentData.class).lines().size());
                case CANCELLED -> multiHandled.add(CANCELLED + ":" + inbox.data(event, CancelData.class).reason());
                default -> { }
            }
        });
    }

    public static final String IO_TOPIC = "test.io.events";

    @KafkaListener(topics = IO_TOPIC)
    void onIoError(String json) {
        deliveries.computeIfAbsent(json, k -> new AtomicInteger()).incrementAndGet();
        throw tools.jackson.core.exc.JacksonIOException.construct(
                new java.io.IOException("Connection reset"));
    }

    public static final String UNWRAPPED_TOPIC = "test.unwrapped.events";

    /** A handler that lets a mapping error escape (the safety net must still dead-letter it at once). */
    @KafkaListener(topics = UNWRAPPED_TOPIC)
    void onUnwrappedMappingError(String json) {
        deliveries.computeIfAbsent(json, k -> new AtomicInteger()).incrementAndGet();
        throw tools.jackson.databind.exc.InvalidFormatException.from((tools.jackson.core.JsonParser) null,
                "unknown enum value", "HOLOGRAM", Mode.class);
    }

    /** A handler that fails with an ordinary (transient) exception. */
    @KafkaListener(topics = TRANSIENT_TOPIC)
    void onTransientFailure(String json) {
        deliveries.computeIfAbsent(json, k -> new AtomicInteger()).incrementAndGet();
        throw new IllegalStateException("database unavailable");
    }
}
