package com.wfp.warehouse.common.outbox;

import com.wfp.warehouse.common.util.Ids;
import com.wfp.warehouse.common.util.Timestamps;
import com.wfp.warehouse.common.web.CorrelationContext;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes an event to the outbox in the caller's transaction (ADR-0006): the event exists if and only if
 * the business change is committed. The CloudEvents 1.0 envelope is built here, once, from the request
 * context (trace, seller); the relay later publishes it unchanged.
 */
@Component
public class OutboxPublisher {

    private static final String SOURCE = "/warehouse-service";

    private final OutboxEventRepository repository;
    private final CorrelationContext correlation;
    private final JsonMapper json;
    private final Clock clock;

    public OutboxPublisher(OutboxEventRepository repository, CorrelationContext correlation,
                           JsonMapper json, Clock clock) {
        this.repository = repository;
        this.correlation = correlation;
        this.json = json;
        this.clock = clock;
    }

    /** @return the CloudEvents {@code id} of the stored event */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID publish(OutboundEvent event) {
        UUID id = Ids.newId();
        var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);

        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("specversion", "1.0");
        envelope.put("id", id.toString());
        envelope.put("source", SOURCE);
        envelope.put("type", event.type());
        envelope.put("subject", event.subject());
        envelope.put("time", Timestamps.format(now));
        envelope.put("datacontenttype", "application/json");
        if (event.sellerId() != null) {
            envelope.put("sellerid", event.sellerId().toString());
        }
        correlation.traceparent().ifPresent(tp -> envelope.put("traceparent", tp));
        envelope.put("data", event.data());

        repository.save(new OutboxEvent(id, event.topic(), event.key(), event.type(), event.subject(),
                json.writeValueAsString(envelope), now));
        return id;
    }
}
