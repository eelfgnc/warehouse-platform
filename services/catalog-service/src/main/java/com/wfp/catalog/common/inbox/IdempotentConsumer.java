package com.wfp.catalog.common.inbox;

import java.util.UUID;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
        handler.accept(event);
        return true;
    }

    IncomingEvent parse(String cloudEventJson) {
        JsonNode root = json.readTree(cloudEventJson);
        String sellerId = root.path("sellerid").asString(null);
        return new IncomingEvent(UUID.fromString(root.path("id").asString()),
                root.path("type").asString(), root.path("subject").asString(null),
                sellerId == null ? null : UUID.fromString(sellerId), root.path("data"));
    }
}
