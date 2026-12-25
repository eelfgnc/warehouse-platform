package com.wfp.inventory.inbound;

import com.wfp.inventory.common.inbox.IdempotentConsumer;
import com.wfp.inventory.quarantine.InspectionCompleted;
import com.wfp.inventory.quarantine.InspectionRejectionService;
import com.wfp.inventory.stock.PutAwayRecorded;
import com.wfp.inventory.stock.PutAwayService;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * UC-INVENTORY-012 and UC-INVENTORY-013. The inbox row and the changes are one transaction. This is the only listener of
 * the shipment topic: further shipment events are added here, because a second listener in the same consumer group would
 * take over some of the partitions. Events of other types are acknowledged without an inbox row.
 */
@Component
@RequiredArgsConstructor
class InboundShipmentListener {

    static final String TOPIC = "inbound.inbound-shipment.events";
    static final String INSPECTED = "inbound.InboundShipmentInspected.v1";
    static final String PUT_AWAY = "inbound.InboundPutAwayRecorded.v1";

    private final IdempotentConsumer inbox;
    private final InspectionRejectionService rejections;
    private final PutAwayService putAway;

    @KafkaListener(topics = TOPIC)
    void onShipmentEvent(String json) {
        inbox.handle(TOPIC, json, INSPECTED, InspectionCompleted.class, (event, data) -> rejections.apply(data));
        inbox.handle(TOPIC, json, PUT_AWAY, PutAwayRecorded.class, (event, data) -> putAway.apply(data));
    }
}
