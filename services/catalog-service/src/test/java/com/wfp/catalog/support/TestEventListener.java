package com.wfp.catalog.support;

import com.wfp.catalog.common.inbox.IdempotentConsumer;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** A consumer wired the way later services wire theirs: listener -> inbox -> handler. Test only. */
@Component
public class TestEventListener {

    public static final String TOPIC = "test.inbound.events";

    public final List<String> handledEventIds = new CopyOnWriteArrayList<>();
    private final IdempotentConsumer inbox;

    TestEventListener(IdempotentConsumer inbox) {
        this.inbox = inbox;
    }

    @KafkaListener(topics = TOPIC)
    void onMessage(String json) {
        inbox.handle(TOPIC, json, event -> handledEventIds.add(event.id().toString()));
    }
}
