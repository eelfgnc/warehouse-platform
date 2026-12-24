package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.inbox.IdempotentConsumer;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * UC-FULFILLMENT-008. This is the only listener of the task topic. The inbox row and the order change are one
 * transaction. Other event types of the topic are acknowledged without a trace; if one of them is needed, switch to
 * the untyped {@link IdempotentConsumer#handle} and add a case, as {@link ReservationListener} does.
 */
@Component
@RequiredArgsConstructor
class TaskListener {

    static final String TOPIC = "warehouse.task.events";
    static final String STARTED = "warehouse.TaskStarted.v1";

    private final IdempotentConsumer inbox;
    private final PickingStartService picking;

    @KafkaListener(topics = TOPIC)
    void onTaskEvent(String json) {
        inbox.handle(TOPIC, json, STARTED, TaskStarted.class, (event, data) -> picking.started(data));
    }
}
