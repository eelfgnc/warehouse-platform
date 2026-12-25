package com.wfp.warehouse.task.fulfillment;

import com.wfp.warehouse.common.inbox.IdempotentConsumer;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** The one listener of the fulfillment order topic; other event types on it are only marked in the inbox. */
@Component
@RequiredArgsConstructor
class FulfillmentOrderListener {

    static final String TOPIC = "fulfillment.fulfillment-order.events";

    private final IdempotentConsumer inbox;
    private final FulfillmentOrderTasks tasks;

    @KafkaListener(topics = TOPIC)
    void onMessage(String json) {
        inbox.handle(TOPIC, json, event -> {
            switch (event.type()) {
                case "fulfillment.FulfillmentOrderReadyForPicking.v1" ->
                        tasks.readyForPicking(event, inbox.data(event, FulfillmentOrderEvents.ReadyForPicking.class));
                case "fulfillment.FulfillmentOrderPicked.v1" ->
                        tasks.picked(event, inbox.data(event, FulfillmentOrderEvents.Picked.class));
                case "fulfillment.FulfillmentOrderPacked.v1" ->
                        tasks.packed(event, inbox.data(event, FulfillmentOrderEvents.Packed.class));
                case "fulfillment.FulfillmentOrderCancelled.v1" ->
                        tasks.cancelled(event, inbox.data(event, FulfillmentOrderEvents.Cancelled.class));
                default -> { } // e.g. FulfillmentOrderCreated: not for us
            }
        });
    }
}
