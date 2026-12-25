package com.wfp.inventory.quarantine;

import com.wfp.inventory.common.audit.AuditEventPublisher;
import com.wfp.inventory.common.outbox.OutboundEvent;
import com.wfp.inventory.common.outbox.OutboxPublisher;
import com.wfp.inventory.common.util.Timestamps;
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

    private final OutboxPublisher outbox;
    private final AuditEventPublisher audit;

    void created(NewLot lot) {
        var inspection = lot.inspection();
        var line = lot.line();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("lotId", lot.id().toString());
        data.put("lotNumber", lot.lotNumber());
        data.put("sellerId", inspection.sellerId().toString());
        data.put("warehouseId", inspection.warehouseId().toString());
        data.put("locationId", lot.location().id().toString());
        data.put("locationCode", lot.location().code());
        data.put("productId", line.productId().toString());
        data.put("sku", line.sku());
        data.put("trackingMode", line.trackingMode().name());
        data.put("quantity", line.rejectedQuantity());
        data.put("units", line.rejectedUnits().stream().map(QuarantineEvents::unit).toList());
        data.put("sourceType", LotSource.INSPECTION.name());
        data.put("sourceShipmentId", inspection.shipmentId().toString());
        data.put("sourceShipmentNumber", inspection.shipmentNumber());
        data.put("reasons", line.rejections().stream().map(QuarantineEvents::reason).toList());
        data.put("attachmentIds", line.attachmentIds().stream().map(UUID::toString).toList());
        data.put("createdAt", Timestamps.format(lot.createdAt()));
        String id = lot.id().toString();
        outbox.publish(new OutboundEvent(TOPIC, id, CREATED, id, inspection.sellerId(), data));

        // seller-visible: no location
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("lotNumber", lot.lotNumber());
        details.put("sku", line.sku());
        details.put("quantity", line.rejectedQuantity());
        details.put("sourceType", LotSource.INSPECTION.name());
        details.put("sourceShipmentNumber", inspection.shipmentNumber());
        audit.recordAsSystem("QUARANTINE_LOT_CREATED", "QUARANTINE_LOT", lot.id(), inspection.sellerId(),
                inspection.warehouseId(), details);
    }

    private static Map<String, Object> unit(InspectionCompleted.Unit u) {
        Map<String, Object> unit = new LinkedHashMap<>();
        unit.put("unitId", u.unitId().toString());
        unit.put("barcode", u.barcode());
        if (u.manufacturerSerial() != null) {
            unit.put("manufacturerSerial", u.manufacturerSerial());
        }
        if (u.reasonCode() != null) {
            unit.put("reasonCode", u.reasonCode().name());
        }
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
