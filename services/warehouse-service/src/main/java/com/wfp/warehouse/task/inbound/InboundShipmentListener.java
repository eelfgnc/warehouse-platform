package com.wfp.warehouse.task.inbound;

import com.wfp.warehouse.common.inbox.IdempotentConsumer;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** The one listener of the inbound shipment topic; other event types on it are only marked in the inbox. */
@Component
@RequiredArgsConstructor
class InboundShipmentListener {

    static final String TOPIC = "inbound.inbound-shipment.events";

    private final IdempotentConsumer inbox;
    private final InboundShipmentTasks tasks;

    @KafkaListener(topics = TOPIC)
    void onMessage(String json) {
        inbox.handle(TOPIC, json, event -> {
            switch (event.type()) {
                case "inbound.InboundShipmentSubmitted.v1" ->
                        tasks.submitted(event, inbox.data(event, InboundEvents.Submitted.class));
                case "inbound.InboundShipmentReceived.v1" ->
                        tasks.received(event, inbox.data(event, InboundEvents.Received.class));
                case "inbound.InboundShipmentInspected.v1" ->
                        tasks.inspected(event, inbox.data(event, InboundEvents.Inspected.class));
                case "inbound.InboundShipmentCompleted.v1" ->
                        tasks.completed(event, inbox.data(event, InboundEvents.Completed.class));
                case "inbound.InboundShipmentCancelled.v1" ->
                        tasks.cancelled(event, inbox.data(event, InboundEvents.Cancelled.class));
                default -> { } // e.g. InboundPutAwayRecorded: not for us
            }
        });
    }
}
