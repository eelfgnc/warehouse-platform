package com.wfp.inventory.quarantine;

import com.wfp.inventory.common.audit.AuditEventPublisher;
import com.wfp.inventory.common.outbox.OutboundEvent;
import com.wfp.inventory.common.outbox.OutboxPublisher;
import com.wfp.inventory.common.util.Timestamps;
import com.wfp.inventory.quarantine.dto.ReturnRecipient;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Events and audit entries of a lot (architecture/services/events.md), written in the caller's transaction. */
@Component
@RequiredArgsConstructor
class QuarantineEvents {

    static final String TOPIC = "inventory.quarantine-lot.events";
    static final String CREATED = "inventory.QuarantineLotCreated.v1";
    static final String DECIDED = "inventory.QuarantineDispositionDecided.v1";
    static final String DISPOSED = "inventory.QuarantineLotDisposed.v1";
    static final String RETURNED = "inventory.QuarantineLotReturned.v1";

    private final QuarantineLotRepository lots;
    private final OutboxPublisher outbox;
    private final AuditEventPublisher audit;

    /**
     * The reason note of a damaged lot is the adjustment's {@code sellerNote}; its staff note is not known here. The
     * audit entry is seller-visible, so it names no location and no text.
     */
    void created(NewLot lot) {
        var source = lot.source();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("lotId", lot.id().toString());
        data.put("lotNumber", lot.lotNumber());
        data.put("sellerId", lot.sellerId().toString());
        data.put("warehouseId", lot.warehouseId().toString());
        data.put("locationId", lot.location().id().toString());
        data.put("locationCode", lot.location().code());
        data.put("productId", lot.productId().toString());
        data.put("sku", lot.sku());
        data.put("trackingMode", lot.trackingMode().name());
        data.put("quantity", lot.quantity());
        data.put("units", lot.units().stream().map(QuarantineEvents::unit).toList());
        data.put("sourceType", source.type().name());
        putIfPresent(data, "sourceShipmentId", source.shipmentId());
        putIfPresent(data, "sourceShipmentNumber", source.shipmentNumber());
        putIfPresent(data, "sourceAdjustmentId", source.adjustmentId());
        data.put("reasons", lot.reasons().stream().map(QuarantineEvents::reason).toList());
        data.put("attachmentIds", lot.attachmentIds().stream().map(UUID::toString).toList());
        data.put("createdAt", Timestamps.format(lot.createdAt()));
        String id = lot.id().toString();
        outbox.publish(new OutboundEvent(TOPIC, id, CREATED, id, lot.sellerId(), data));

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("lotNumber", lot.lotNumber());
        details.put("sku", lot.sku());
        details.put("quantity", lot.quantity());
        details.put("sourceType", source.type().name());
        putIfPresent(details, "sourceShipmentNumber", source.shipmentNumber());
        if (source.type() == LotSource.INSPECTION) {
            audit.recordAsSystem("QUARANTINE_LOT_CREATED", "QUARANTINE_LOT", lot.id(), lot.sellerId(),
                    lot.warehouseId(), details);
        } else {
            audit.record("QUARANTINE_LOT_CREATED", "QUARANTINE_LOT", lot.id(), lot.sellerId(), lot.warehouseId(),
                    details);
        }
    }

    /**
     * The recipient is personal data: it goes into the event (the consumers need it) and never into the audit details.
     */
    void decided(QuarantineLotRepository.Lot lot, Decision decision) {
        Map<String, Object> data = common(lot);
        data.put("decision", decision.decision().name());
        if (decision.recipient() != null) {
            data.put("returnRecipient", recipient(decision.recipient()));
        }
        data.put("decidedByUserId", decision.decidedBy().toString());
        data.put("decidedAt", Timestamps.format(decision.decidedAt()));
        String id = lot.id().toString();
        outbox.publish(new OutboundEvent(TOPIC, id, DECIDED, id, lot.sellerId(), data));

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("lotNumber", lot.lotNumber());
        details.put("decision", decision.decision().name());
        audit.record("QUARANTINE_DECISION_MADE", "QUARANTINE_LOT", lot.id(), lot.sellerId(), lot.warehouseId(),
                details);
    }

    /** The disposal note is staff-only: it goes neither into the event nor into the audit details. */
    void disposed(QuarantineLotRepository.Lot lot, Disposal disposal) {
        Map<String, Object> data = common(lot);
        data.put("disposedByUserId", disposal.disposedBy().toString());
        data.put("disposedAt", Timestamps.format(disposal.disposedAt()));
        String id = lot.id().toString();
        outbox.publish(new OutboundEvent(TOPIC, id, DISPOSED, id, lot.sellerId(), data));

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("lotNumber", lot.lotNumber());
        details.put("sku", lot.sku());
        details.put("quantity", lot.quantity());
        audit.record("QUARANTINE_DISPOSED", "QUARANTINE_LOT", lot.id(), lot.sellerId(), lot.warehouseId(), details);
    }

    /** Consumed from fulfillment, so the audit actor is the system. The recipient is not repeated here. */
    void returned(QuarantineLotRepository.Lot lot, ReturnShipment shipment) {
        Map<String, Object> data = common(lot);
        data.put("returnOrderId", shipment.orderId().toString());
        data.put("carrier", shipment.carrier());
        data.put("trackingNumber", shipment.trackingNumber());
        data.put("returnedAt", Timestamps.format(shipment.shippedAt()));
        String id = lot.id().toString();
        outbox.publish(new OutboundEvent(TOPIC, id, RETURNED, id, lot.sellerId(), data));

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("lotNumber", lot.lotNumber());
        details.put("returnOrderId", shipment.orderId().toString());
        details.put("carrier", shipment.carrier());
        details.put("trackingNumber", shipment.trackingNumber());
        audit.recordAsSystem("QUARANTINE_RETURNED", "QUARANTINE_LOT", lot.id(), lot.sellerId(), lot.warehouseId(),
                details);
    }

    /** The common lot fields of an existing lot. */
    private Map<String, Object> common(QuarantineLotRepository.Lot lot) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("lotId", lot.id().toString());
        data.put("lotNumber", lot.lotNumber());
        data.put("sellerId", lot.sellerId().toString());
        data.put("warehouseId", lot.warehouseId().toString());
        data.put("locationId", lot.locationId().toString());
        // read-model rows are never deleted, and a lot is only created at a known location
        data.put("locationCode", lots.location(lot.locationId()).orElseThrow().code());
        data.put("productId", lot.productId().toString());
        data.put("sku", lot.sku());
        data.put("trackingMode", lot.trackingMode().name());
        data.put("quantity", lot.quantity());
        data.put("units", lots.units(lot.id()).stream()
                .map(u -> unit(u.unitId(), u.barcode(), u.manufacturerSerial(), u.reasonCode())).toList());
        data.put("sourceType", lot.sourceType().name());
        putIfPresent(data, "sourceShipmentId", lot.sourceShipmentId());
        putIfPresent(data, "sourceShipmentNumber", lot.sourceShipmentNumber());
        putIfPresent(data, "sourceAdjustmentId", lot.sourceAdjustmentId());
        return data;
    }

    private static Map<String, Object> recipient(ReturnRecipient r) {
        Map<String, Object> address = new LinkedHashMap<>();
        address.put("line1", r.address().line1());
        putIfPresent(address, "line2", r.address().line2());
        address.put("city", r.address().city());
        address.put("postalCode", r.address().postalCode());
        putIfPresent(address, "region", r.address().region());
        address.put("country", r.address().country());

        Map<String, Object> recipient = new LinkedHashMap<>();
        recipient.put("name", r.name());
        recipient.put("phone", r.phone());
        recipient.put("email", r.email());
        recipient.put("address", address);
        return recipient;
    }

    private static void putIfPresent(Map<String, Object> target, String name, Object value) {
        if (value != null) {
            target.put(name, value.toString());
        }
    }

    private static Map<String, Object> unit(InspectionCompleted.Unit u) {
        return unit(u.unitId(), u.barcode(), u.manufacturerSerial(),
                u.reasonCode() == null ? null : u.reasonCode().name());
    }

    private static Map<String, Object> unit(UUID unitId, String barcode, String manufacturerSerial, String reasonCode) {
        Map<String, Object> unit = new LinkedHashMap<>();
        unit.put("unitId", unitId.toString());
        unit.put("barcode", barcode);
        putIfPresent(unit, "manufacturerSerial", manufacturerSerial);
        putIfPresent(unit, "reasonCode", reasonCode);
        return unit;
    }

    private static Map<String, Object> reason(InspectionCompleted.Rejection r) {
        Map<String, Object> reason = new LinkedHashMap<>();
        reason.put("reasonCode", r.reasonCode().name());
        reason.put("quantity", r.quantity());
        if (r.note() != null) {
            reason.put("note", r.note());
        }
        return reason;
    }
}
