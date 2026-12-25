package com.wfp.warehouse.task.quarantine;

import com.wfp.warehouse.common.inbox.IdempotentConsumer;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** The one listener of the quarantine lot topic; other event types on it are only marked in the inbox. */
@Component
@RequiredArgsConstructor
class QuarantineLotListener {

    static final String TOPIC = "inventory.quarantine-lot.events";

    private final IdempotentConsumer inbox;
    private final QuarantineLotTasks tasks;

    @KafkaListener(topics = TOPIC)
    void onMessage(String json) {
        inbox.handle(TOPIC, json, event -> {
            switch (event.type()) {
                case "inventory.QuarantineDispositionDecided.v1" ->
                        tasks.decided(event, inbox.data(event, QuarantineLotEvents.Decided.class));
                case "inventory.QuarantineLotDisposed.v1" ->
                        tasks.disposed(event, inbox.data(event, QuarantineLotEvents.Disposed.class));
                default -> { } // e.g. QuarantineLotCreated: not for us
            }
        });
    }
}
