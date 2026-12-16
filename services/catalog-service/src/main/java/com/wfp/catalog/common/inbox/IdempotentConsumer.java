package com.wfp.catalog.common.inbox;

import com.wfp.catalog.common.web.CorrelationContext;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Inbox helper (ADR-0006 decision 2, ADR-0018 6.2). Kafka delivers at least once, so every consumer wraps its
 * handler in {@link #handle}: the event ID is inserted into {@code processed_event} in the same transaction as
 * the handler's own changes. A duplicate inserts nothing and the handler is skipped; a failing handler rolls
 * back its changes and the inbox row together, so the redelivery is processed again.
 *
 * <p>The trace of the event ({@code traceparent} attribute) is put in the logging context while the handler runs,
 * so handler logs and the outbox/audit events written by the handler carry the original trace ID (ADR-0012).
 *
 * <p>Errors (TL-9): an envelope that cannot be parsed throws {@link NonRetryableEventException} (straight to the
 * dead-letter topic); handlers throw the same for impossible states or unknown enum values. Any other exception is
 * treated as transient and retried. Late events whose effect already happened are simply ignored by the handler.
 *
 * <pre>{@code
 * @KafkaListener(topics = "inbound.inbound-shipment.events")
 * void onMessage(String json) {
 *     inbox.handle("inbound.inbound-shipment.events", json, event -> lockTrackingModes(event));
 * }
 * }</pre>
 */
@Component
public class IdempotentConsumer {

    private static final Logger log = LoggerFactory.getLogger(IdempotentConsumer.class);
    private static final Pattern TRACEPARENT = Pattern.compile("^00-([0-9a-f]{32})-[0-9a-f]{16}-[0-9a-f]{2}$");

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public IdempotentConsumer(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** @return true if the handler ran, false if the event was a duplicate */
    @Transactional
    public boolean handle(String topic, String cloudEventJson, Consumer<IncomingEvent> handler) {
        IncomingEvent event = parse(cloudEventJson);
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
        String previousTraceparent = MDC.get(CorrelationContext.MDC_TRACEPARENT);
        var matcher = event.traceparent() == null ? null : TRACEPARENT.matcher(event.traceparent());
        boolean traced = matcher != null && matcher.matches();
        if (traced) {
            MDC.put(CorrelationContext.MDC_TRACE_ID, matcher.group(1));
            MDC.put(CorrelationContext.MDC_TRACEPARENT, event.traceparent());
        }
        try {
            handler.accept(event);
        } finally {
            if (traced) {
                restore(CorrelationContext.MDC_TRACE_ID, previousTraceId);
                restore(CorrelationContext.MDC_TRACEPARENT, previousTraceparent);
            }
        }
        return true;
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
                    root.path("type").asString(), root.path("subject").asString(null),
                    sellerId == null ? null : UUID.fromString(sellerId),
                    root.path("traceparent").asString(null), root.path("data"));
        } catch (RuntimeException e) {
            log.error("Unparsable CloudEvent, sending to the dead-letter topic: {}", e.toString());
            throw new NonRetryableEventException("Invalid CloudEvents envelope", e);
        }
    }
}
