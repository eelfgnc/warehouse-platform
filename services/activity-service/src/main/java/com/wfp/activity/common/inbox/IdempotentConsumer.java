package com.wfp.activity.common.inbox;

import com.wfp.activity.common.web.CorrelationContext;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Inbox helper (ADR-0006 decision 2, ADR-0018 6.2). Kafka delivers at least once, so every consumer wraps its
 * handler in {@link #handle}: the event ID is inserted into {@code processed_event} in the same transaction as
 * the handler's own changes. A duplicate inserts nothing and the handler is skipped; a failing handler rolls
 * back its changes and the inbox row together, so the redelivery is processed again.
 *
 * <p>The trace of the event ({@code traceparent} attribute) is put in the logging context while the handler runs,
 * so handler logs carry the original trace ID (ADR-0012). The
 * consumer starts no span of its own: {@code spanId} in its log lines is the span that published the event.
 *
 * <p>Errors (TL-9): an envelope that cannot be parsed throws {@link NonRetryableEventException} (straight to the
 * dead-letter topic); handlers throw the same for impossible states or unknown enum values. Any other exception is
 * treated as transient and retried. Late events whose effect already happened are simply ignored by the handler.
 *
 * <p><b>One event type on the topic of interest</b> (the usual case; our topics carry several types, a consumer
 * normally needs one): name the type. Other types are acknowledged and ignored <em>before</em> anything is mapped
 * or written (no inbox row, return value false), so new and parallel versions of other events are harmless.
 * <pre>{@code
 * @KafkaListener(topics = "inbound.inbound-shipment.events")
 * void onMessage(String json) {
 *     inbox.handle("inbound.inbound-shipment.events", json, "inbound.InboundShipmentSubmitted.v1",
 *             ShipmentSubmitted.class, (event, data) -> lockTrackingModes(event, data));
 * }
 * }</pre>
 *
 * <p><b>Several event types:</b> use the untyped {@link #handle(String, String, Consumer)} (one call, one inbox
 * row per event; every type gets a row, also the ones the switch ignores) and map per type with
 * {@link #data(IncomingEvent, Class)}:
 * <pre>{@code
 * inbox.handle(topic, json, event -> {
 *     switch (event.type()) {
 *         case "inbound.InboundShipmentSubmitted.v1" -> onSubmitted(inbox.data(event, ShipmentSubmitted.class));
 *         case "inbound.InboundShipmentCancelled.v1" -> onCancelled(inbox.data(event, ShipmentCancelled.class));
 *         default -> { } // not for us: acknowledged
 *     }
 * });
 * }</pre>
 *
 * <p>Mapping to a record: unknown fields are ignored (tolerant reader); an unknown enum value, a wrong type or
 * missing {@code data} is a {@link NonRetryableEventException}. A <em>missing required field</em> is {@code null} in
 * the record, so required reference fields must be checked in the record's compact constructor with
 * {@code Objects.requireNonNull(lines, "lines")}; that failure is non-retryable too (a missing primitive such as
 * {@code int} is rejected by the mapping itself). Dead-lettered records are logged once at ERROR by the error
 * handler ({@code KafkaConsumerConfig}), without payload. Every consumer needs a listener test that sends an
 * event with the type name copied from {@code events.md}: a misspelled type would otherwise ignore every event.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class IdempotentConsumer {

    /** {@code <domain>.<EventName>.v<major>}, e.g. {@code inbound.InboundShipmentSubmitted.v1} (events.md). */
    private static final Pattern EVENT_TYPE = Pattern.compile("^[a-z][a-z0-9-]*\\.[A-Z][A-Za-z0-9]*\\.v[0-9]+$");
    private static final Pattern TRACEPARENT = Pattern.compile("^00-([0-9a-f]{32})-([0-9a-f]{16})-[0-9a-f]{2}$");

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** @return true if the handler ran, false if the event was a duplicate */
    @Transactional
    public boolean handle(String topic, String cloudEventJson, Consumer<IncomingEvent> handler) {
        return process(topic, parse(cloudEventJson), handler);
    }

    private boolean process(String topic, IncomingEvent event, Consumer<IncomingEvent> handler) {
        int inserted = jdbc.sql("""
                        INSERT INTO processed_event (event_id, event_type, topic) VALUES (?, ?, ?)
                        ON CONFLICT (event_id) DO NOTHING
                        """)
                .params(event.id(), event.type(), topic)
                .update();
        if (inserted == 0) {
            log.info("Skipping duplicate event {} ({})", event.id(), event.type());
            return false;
        }
        String previousTraceId = MDC.get(CorrelationContext.MDC_TRACE_ID);
        String previousSpanId = MDC.get(CorrelationContext.MDC_SPAN_ID);
        String previousTraceparent = MDC.get(CorrelationContext.MDC_TRACEPARENT);
        var matcher = event.traceparent() == null ? null : TRACEPARENT.matcher(event.traceparent());
        boolean traced = matcher != null && matcher.matches();
        if (traced) {
            MDC.put(CorrelationContext.MDC_TRACE_ID, matcher.group(1));
            MDC.put(CorrelationContext.MDC_SPAN_ID, matcher.group(2));
            MDC.put(CorrelationContext.MDC_TRACEPARENT, event.traceparent());
        }
        try {
            handler.accept(event);
        } finally {
            if (traced) {
                restore(CorrelationContext.MDC_TRACE_ID, previousTraceId);
                restore(CorrelationContext.MDC_SPAN_ID, previousSpanId);
                restore(CorrelationContext.MDC_TRACEPARENT, previousTraceparent);
            }
        }
        return true;
    }

    /**
     * Handles only events of {@code eventType}, with {@code data} mapped to {@code dataType} (see the class
     * comment). Any other type is acknowledged and ignored: no inbox row, nothing mapped.
     *
     * @throws IllegalArgumentException if {@code eventType} is not of the form {@code <domain>.<EventName>.v<major>}
     * @return true if the handler ran, false if the event was of another type or a duplicate
     */
    @Transactional
    public <D> boolean handle(String topic, String cloudEventJson, String eventType, Class<D> dataType,
                              BiConsumer<IncomingEvent, D> handler) {
        if (!EVENT_TYPE.matcher(eventType).matches()) {
            // a wrong constant would otherwise acknowledge and drop every event without a trace
            throw new IllegalArgumentException("Not an event type name (<domain>.<EventName>.v<major>): " + eventType);
        }
        IncomingEvent event = parse(cloudEventJson);
        if (!eventType.equals(event.type())) {
            log.debug("Ignoring event {} of type {} (expected {})", event.id(), event.type(), eventType);
            return false;
        }
        return process(topic, event, e -> handler.accept(e, data(e, dataType)));
    }

    /**
     * For a consumer of several event types that must leave no inbox row for the events it has nothing to do with
     * (another type, or a condition on the payload that is not met). {@code prepare} runs before the inbox insert and
     * must not write anything; an empty result acknowledges the event and ignores it.
     *
     * @return true if the handler ran, false if the event was ignored or a duplicate
     */
    @Transactional
    public <P> boolean handlePrepared(String topic, String cloudEventJson,
                                      Function<IncomingEvent, Optional<P>> prepare,
                                      BiConsumer<IncomingEvent, P> handler) {
        IncomingEvent event = parse(cloudEventJson);
        Optional<P> prepared = prepare.apply(event);
        return prepared.isPresent() && process(topic, event, e -> handler.accept(e, prepared.get()));
    }

    /**
     * Maps the {@code data} of an event to a record, for handlers of several event types. A mapping error or
     * missing data throws {@link NonRetryableEventException}.
     */
    public <D> D data(IncomingEvent event, Class<D> dataType) {
        D data;
        try {
            data = event.data() == null || event.data().isMissingNode() || event.data().isNull()
                    ? null : json.treeToValue(event.data(), dataType);
        } catch (JacksonException e) {
            throw new NonRetryableEventException(
                    "Data of event " + event.id() + " does not match " + dataType.getSimpleName(), e);
        }
        if (data == null) {
            throw new NonRetryableEventException("Event " + event.id() + " has no data");
        }
        return data;
    }

    private static void restore(String key, String previous) {
        if (previous == null) {
            MDC.remove(key);
        } else {
            MDC.put(key, previous);
        }
    }

    IncomingEvent parse(String cloudEventJson) {
        try {
            JsonNode root = json.readTree(cloudEventJson);
            if (root.path("type").asString().isBlank()) {
                throw new IllegalArgumentException("missing type");
            }
            String sellerId = root.path("sellerid").asString(null);
            return new IncomingEvent(UUID.fromString(root.path("id").asString()),
                    root.path("type").asString(), root.path("source").asString(null), root.path("subject").asString(null),
                    sellerId == null ? null : UUID.fromString(sellerId),
                    root.path("traceparent").asString(null), root.path("data"));
        } catch (RuntimeException e) {
            throw new NonRetryableEventException("Invalid CloudEvents envelope", e);
        }
    }
}
