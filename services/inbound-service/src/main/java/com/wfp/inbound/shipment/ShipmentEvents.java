package com.wfp.inbound.shipment;

import com.wfp.inbound.common.audit.AuditEventPublisher;
import com.wfp.inbound.common.outbox.OutboundEvent;
import com.wfp.inbound.common.outbox.OutboxPublisher;
import com.wfp.inbound.common.util.Timestamps;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Events and audit entries of a shipment (architecture/services/events.md), written in the caller's transaction. */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ShipmentEvents {

    static final String TOPIC = "inbound.inbound-shipment.events";
    static final String SUBMITTED = "inbound.InboundShipmentSubmitted.v1";
    static final String CANCELLED = "inbound.InboundShipmentCancelled.v1";
    static final String RECEIVED = "inbound.InboundShipmentReceived.v1";
    static final String INSPECTED = "inbound.InboundShipmentInspected.v1";
    static final String PUT_AWAY = "inbound.InboundPutAwayRecorded.v1";
    static final String COMPLETED = "inbound.InboundShipmentCompleted.v1";

    private final OutboxPublisher outbox;
    private final AuditEventPublisher audit;

    void submitted(InboundShipment s) {
        Map<String, Object> data = commonFields(s);
        data.put("expectedArrivalDate", s.getExpectedArrivalDate().toString());
        data.put("lines", s.getLines().stream().map(ShipmentEvents::line).toList());
        data.put("packageCount", s.getPackages().size());
        data.put("packages", s.getPackages().stream().map(ShipmentEvents::pack).toList());
        data.put("submittedAt", Timestamps.format(s.getSubmittedAt()));
        publish(SUBMITTED, s, data);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("shipmentNumber", s.getShipmentNumber());
        details.put("lineCount", s.getLines().size());
        details.put("packageCount", s.getPackages().size());
        details.put("expectedArrivalDate", s.getExpectedArrivalDate().toString());
        record("INBOUND_SHIPMENT_SUBMITTED", s, details);
    }

    void received(InboundShipment s) {
        Map<String, Object> data = commonFields(s);
        data.put("lines", s.getLines().stream().map(ShipmentEvents::receivedLine).toList());
        data.put("hasDiscrepancy", s.getHasDiscrepancy());
        data.put("packagesReceivedCount", s.getPackagesReceivedCount());
        var flagged = s.getPackages().stream().filter(p -> !p.getReceiptFlags().isEmpty())
                .map(p -> Map.of("packageId", p.getId().toString(), "flags", p.getReceiptFlags())).toList();
        if (!flagged.isEmpty()) {
            data.put("packageFlags", flagged);
        }
        data.put("receivedByUserId", s.getReceivedByUserId().toString());
        data.put("receivedAt", Timestamps.format(s.getReceivedAt()));
        publish(RECEIVED, s, data);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("shipmentNumber", s.getShipmentNumber());
        details.put("hasDiscrepancy", s.getHasDiscrepancy());
        details.put("packagesReceivedCount", s.getPackagesReceivedCount());
        details.put("lines", s.getLines().stream().map(ShipmentEvents::quantities).toList());
        record("INBOUND_RECEIPT_RECORDED", s, details);
    }

    void inspected(InboundShipment s) {
        Map<String, Object> data = commonFields(s);
        data.put("lines", s.getLines().stream().map(ShipmentEvents::inspectedLine).toList());
        if (s.getQuarantineLocationId() != null) {
            data.put("quarantineLocationId", s.getQuarantineLocationId().toString());
        }
        data.put("inspectedByUserId", s.getInspectedByUserId().toString());
        data.put("inspectedAt", Timestamps.format(s.getInspectedAt()));
        publish(INSPECTED, s, data);

        // no location here: the seller can see this entry
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("shipmentNumber", s.getShipmentNumber());
        details.put("lines", s.getLines().stream().map(ShipmentEvents::inspectionSummary).toList());
        record("INSPECTION_COMPLETED", s, details);
    }

    /** One event per put away, with exactly what it placed. */
    void putAwayRecorded(InboundShipment s, InboundPutAway putAway, List<PutAwayPlacement> placements) {
        Map<String, Object> data = commonFields(s);
        data.put("putAwayId", putAway.getId().toString());
        data.put("items", placements.stream().map(ShipmentEvents::putAwayItem).toList());
        data.put("recordedByUserId", putAway.getRecordedByUserId().toString());
        data.put("recordedAt", Timestamps.format(putAway.getRecordedAt()));
        publish(PUT_AWAY, s, data);

        // per product and without locations: the seller can see this entry
        Map<String, Integer> quantities = new LinkedHashMap<>();
        placements.forEach(p -> quantities.merge(p.line().getSku(), p.quantity(), Integer::sum));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("shipmentNumber", s.getShipmentNumber());
        details.put("putAwayId", putAway.getId().toString());
        details.put("items", quantities.entrySet().stream()
                .map(e -> Map.of("sku", e.getKey(), "quantity", e.getValue())).toList());
        record("PUT_AWAY_RECORDED", s, details);
    }

    /** The last put away completed the shipment. */
    void completedByPutAway(InboundShipment s) {
        Map<String, Object> data = commonFields(s);
        data.put("lines", s.getLines().stream().map(ShipmentEvents::completedLine).toList());
        data.put("completedByUserId", s.getCompletedByUserId().toString());
        data.put("completedAt", Timestamps.format(s.getCompletedAt()));
        publish(COMPLETED, s, data);
    }

    /** Nothing was accepted, so nobody put anything away: no {@code completedByUserId} (TL-8). */
    void completedAtInspection(InboundShipment s) {
        Map<String, Object> data = commonFields(s);
        data.put("lines", s.getLines().stream().map(ShipmentEvents::completedLine).toList());
        data.put("completedAt", Timestamps.format(s.getCompletedAt()));
        publish(COMPLETED, s, data);
    }

    /** Cancelled by the seller: with the seller's own text and without a reason code (TL-33). */
    void cancelledBySeller(InboundShipment s, UUID userId) {
        Map<String, Object> data = commonFields(s);
        data.put("previousStatus", s.getCancelledFromStatus().name());
        putIfPresent(data, "reason", s.getCancelReason());
        data.put("cancelledByUserId", userId.toString());
        data.put("cancelledAt", Timestamps.format(s.getCancelledAt()));
        publish(CANCELLED, s, data);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("shipmentNumber", s.getShipmentNumber());
        details.put("previousStatus", s.getCancelledFromStatus().name());
        putIfPresent(details, "reason", s.getCancelReason());
        record("INBOUND_SHIPMENT_CANCELLED", s, details);
    }

    /** Cancelled by staff: with the reason code. The note is for the audit log only, never for the event (TL-33). */
    void cancelledByStaff(InboundShipment s, UUID userId) {
        Map<String, Object> data = commonFields(s);
        data.put("previousStatus", s.getCancelledFromStatus().name());
        data.put("reasonCode", s.getCancelReasonCode());
        data.put("cancelledByUserId", userId.toString());
        data.put("cancelledAt", Timestamps.format(s.getCancelledAt()));
        publish(CANCELLED, s, data);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("shipmentNumber", s.getShipmentNumber());
        details.put("previousStatus", s.getCancelledFromStatus().name());
        details.put("reasonCode", s.getCancelReasonCode());
        putIfPresent(details, "note", s.getCancelNote());
        record("INBOUND_SHIPMENT_CANCELLED", s, details);
    }

    private static Map<String, Object> commonFields(InboundShipment s) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("shipmentId", s.getId().toString());
        data.put("shipmentNumber", s.getShipmentNumber());
        data.put("sellerId", s.getSellerId().toString());
        data.put("warehouseId", s.getWarehouseId().toString());
        return data;
    }

    private static Map<String, Object> line(InboundShipmentLine l) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("lineId", l.getId().toString());
        line.put("productId", l.getProductId().toString());
        line.put("sku", l.getSku());
        line.put("trackingMode", l.getTrackingMode().name());
        line.put("expectedQuantity", l.getExpectedQuantity());
        return line;
    }

    private static Map<String, Object> receivedLine(InboundShipmentLine l) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("lineId", l.getId().toString());
        line.put("productId", l.getProductId().toString());
        line.put("sku", l.getSku());
        line.put("expectedQuantity", l.getExpectedQuantity());
        line.put("receivedQuantity", l.getReceivedQuantity());
        return line;
    }

    private static Map<String, Object> quantities(InboundShipmentLine l) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("sku", l.getSku());
        line.put("expectedQuantity", l.getExpectedQuantity());
        line.put("receivedQuantity", l.getReceivedQuantity());
        return line;
    }

    private static Map<String, Object> inspectedLine(InboundShipmentLine l) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("lineId", l.getId().toString());
        line.put("productId", l.getProductId().toString());
        line.put("sku", l.getSku());
        line.put("trackingMode", l.getTrackingMode().name());
        line.put("acceptedQuantity", l.getAcceptedQuantity());
        line.put("rejectedQuantity", l.getRejectedQuantity());
        line.put("acceptedUnits", units(l, UnitOutcome.ACCEPTED));
        line.put("rejectedUnits", units(l, UnitOutcome.REJECTED));
        line.put("rejections", l.getRejections().stream().map(r -> {
            Map<String, Object> rejection = reasonAndQuantity(r);
            putIfPresent(rejection, "note", r.getNote());
            return rejection;
        }).toList());
        line.put("attachmentIds", l.getAttachmentIds().stream().map(UUID::toString).toList());
        return line;
    }

    private static List<Map<String, Object>> units(InboundShipmentLine l, UnitOutcome outcome) {
        return l.getUnits().stream().filter(u -> u.getOutcome() == outcome).map(ShipmentEvents::unit).toList();
    }

    /** The {@code Unit} of events.md; only a rejected unit has a reason code. */
    private static Map<String, Object> unit(InboundUnit u) {
        Map<String, Object> unit = new LinkedHashMap<>();
        unit.put("unitId", u.getId().toString());
        unit.put("barcode", u.getBarcode());
        putIfPresent(unit, "manufacturerSerial", u.getManufacturerSerial());
        putIfPresent(unit, "reasonCode", u.getReasonCode() == null ? null : u.getReasonCode().name());
        return unit;
    }

    private static Map<String, Object> reasonAndQuantity(InboundLineRejection r) {
        Map<String, Object> rejection = new LinkedHashMap<>();
        rejection.put("reasonCode", r.getReasonCode().name());
        rejection.put("quantity", r.getQuantity());
        return rejection;
    }

    private static Map<String, Object> inspectionSummary(InboundShipmentLine l) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("sku", l.getSku());
        line.put("acceptedQuantity", l.getAcceptedQuantity());
        line.put("rejectedQuantity", l.getRejectedQuantity());
        line.put("rejections", l.getRejections().stream().map(ShipmentEvents::reasonAndQuantity).toList());
        return line;
    }

    private static Map<String, Object> putAwayItem(PutAwayPlacement p) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("productId", p.line().getProductId().toString());
        item.put("trackingMode", p.line().getTrackingMode().name());
        item.put("locationId", p.locationId().toString());
        item.put("quantity", p.quantity());
        item.put("units", p.units().stream().map(ShipmentEvents::unit).toList());
        return item;
    }

    private static Map<String, Object> completedLine(InboundShipmentLine l) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("productId", l.getProductId().toString());
        line.put("sku", l.getSku());
        line.put("expectedQuantity", l.getExpectedQuantity());
        line.put("receivedQuantity", l.getReceivedQuantity());
        line.put("acceptedQuantity", l.getAcceptedQuantity());
        line.put("rejectedQuantity", l.getRejectedQuantity());
        line.put("putAwayQuantity", l.getPutAwayQuantity());
        return line;
    }

    private static Map<String, Object> pack(InboundPackage p) {
        Map<String, Object> pack = new LinkedHashMap<>();
        pack.put("packageId", p.getId().toString());
        putIfPresent(pack, "carrier", p.getCarrier());
        putIfPresent(pack, "trackingNumber", p.getTrackingNumber());
        return pack;
    }

    private static void putIfPresent(Map<String, Object> target, String key, Object value) {
        if (value != null) {
            target.put(key, value);
        }
    }

    private void publish(String type, InboundShipment s, Map<String, Object> data) {
        String id = s.getId().toString();
        outbox.publish(new OutboundEvent(TOPIC, id, type, id, s.getSellerId(), data));
    }

    private void record(String action, InboundShipment s, Map<String, Object> details) {
        audit.record(action, "INBOUND_SHIPMENT", s.getId(), s.getSellerId(), s.getWarehouseId(), details);
    }
}
