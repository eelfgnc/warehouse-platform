package com.wfp.attachment.attachment;

import com.wfp.attachment.attachment.AttachmentLinker.ResourceType;
import com.wfp.attachment.common.inbox.IdempotentConsumer;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * The events that link attachments (UC-ATTACHMENT-005), one listener per topic. Other event types on these topics are
 * ignored without an inbox row. A missing required field is not retried (E2).
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AttachmentLinkListener {

    static final String INBOUND_TOPIC = "inbound.inbound-shipment.events";
    static final String INSPECTED = "inbound.InboundShipmentInspected.v1";
    static final String FULFILLMENT_TOPIC = "fulfillment.fulfillment-order.events";
    static final String PACKED = "fulfillment.FulfillmentOrderPacked.v1";
    static final String QUARANTINE_TOPIC = "inventory.quarantine-lot.events";
    static final String LOT_CREATED = "inventory.QuarantineLotCreated.v1";

    private final IdempotentConsumer inbox;
    private final AttachmentLinker linker;

    @KafkaListener(topics = INBOUND_TOPIC)
    void onInboundShipment(String json) {
        inbox.handle(INBOUND_TOPIC, json, INSPECTED, Inspected.class, (event, data) -> linker.link(event,
                ResourceType.INBOUND_SHIPMENT, data.shipmentId(), data.sellerId(),
                data.lines().stream().flatMap(line -> line.attachmentIds().stream()).toList(), data.inspectedAt()));
    }

    @KafkaListener(topics = FULFILLMENT_TOPIC)
    void onFulfillmentOrder(String json) {
        inbox.handle(FULFILLMENT_TOPIC, json, PACKED, Packed.class, (event, data) -> linker.link(event,
                ResourceType.FULFILLMENT_ORDER, data.orderId(), data.sellerId(), data.attachmentIds(),
                data.packedAt()));
    }

    @KafkaListener(topics = QUARANTINE_TOPIC)
    void onQuarantineLot(String json) {
        inbox.handle(QUARANTINE_TOPIC, json, LOT_CREATED, LotCreated.class, (event, data) -> linker.link(event,
                ResourceType.QUARANTINE_LOT, data.lotId(), data.sellerId(), data.attachmentIds(), data.createdAt()));
    }

    record Inspected(UUID shipmentId, UUID sellerId, List<Line> lines, Instant inspectedAt) {
        Inspected {
            Objects.requireNonNull(shipmentId, "shipmentId");
            Objects.requireNonNull(sellerId, "sellerId");
            Objects.requireNonNull(inspectedAt, "inspectedAt");
            lines = List.copyOf(lines);
        }

        record Line(List<UUID> attachmentIds) {
            Line {
                attachmentIds = List.copyOf(attachmentIds);
            }
        }
    }

    record Packed(UUID orderId, UUID sellerId, List<UUID> attachmentIds, Instant packedAt) {
        Packed {
            Objects.requireNonNull(orderId, "orderId");
            Objects.requireNonNull(sellerId, "sellerId");
            Objects.requireNonNull(packedAt, "packedAt");
            attachmentIds = List.copyOf(attachmentIds);
        }
    }

    record LotCreated(UUID lotId, UUID sellerId, List<UUID> attachmentIds, Instant createdAt) {
        LotCreated {
            Objects.requireNonNull(lotId, "lotId");
            Objects.requireNonNull(sellerId, "sellerId");
            Objects.requireNonNull(createdAt, "createdAt");
            attachmentIds = List.copyOf(attachmentIds);
        }
    }
}
