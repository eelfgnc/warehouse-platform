package com.wfp.catalog.support;

import com.wfp.catalog.common.inbox.IdempotentConsumer;
import com.wfp.catalog.common.web.CorrelationContext;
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

    /** A handler that fails with an ordinary (transient) exception. */
    @KafkaListener(topics = TRANSIENT_TOPIC)
    void onTransientFailure(String json) {
        deliveries.computeIfAbsent(json, k -> new AtomicInteger()).incrementAndGet();
        throw new IllegalStateException("database unavailable");
    }
}
