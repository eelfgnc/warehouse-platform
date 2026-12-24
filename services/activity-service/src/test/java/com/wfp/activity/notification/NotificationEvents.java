package com.wfp.activity.notification;

import java.util.List;
import java.util.UUID;

/**
 * The consumed events of UC-ACTIVITY-004 as their producers write them (field lists of
 * architecture/services/events.md; type names copied from there), including warehouse data, staff IDs and a staff
 * note, none of which may reach a text.
 */
final class NotificationEvents {

    static final UUID SELLER = UUID.fromString("0198c3a0-0000-7000-8000-0000000000a1");
    static final UUID APPLICANT = UUID.fromString("0198c3a0-0000-7000-8000-000000000001");
    static final UUID RESOURCE = UUID.fromString("0198c3a0-0000-7000-8000-0000000000c1");
    static final String WAREHOUSE_ID = "0198c3a0-0000-7000-8000-0000000000b1";
    static final String LOCATION_ID = "0198c3a0-0000-7000-8000-0000000000e1";
    static final String LOCATION_CODE = "QUAR-07-03";
    static final String STAFF_NOTE = "STAFF-ONLY-NOTE";

    /** Fields that carry warehouse data in one event or another; unknown ones are ignored. */
    private static final String WAREHOUSE_DATA = """
            "warehouseId":"%s","warehouseCode":"WH-IST-9","locationId":"%s","locationCode":"%s",\
            "quarantineLocationId":"%s","note":"%s",""".formatted(WAREHOUSE_ID, LOCATION_ID, LOCATION_CODE,
            LOCATION_ID, STAFF_NOTE);

    private NotificationEvents() {
    }

    /** What no seller or applicant text may contain. */
    static List<String> forbidden() {
        return List.of(WAREHOUSE_ID, LOCATION_ID, LOCATION_CODE, "WH-IST-9", STAFF_NOTE);
    }

    record Event(String topic, String type, String data) {

        String json(UUID id) {
            return """
                    {"specversion":"1.0","id":"%s","source":"/test","type":"%s","subject":"%s",
                     "time":"2026-12-24T09:30:00.123Z","datacontenttype":"application/json","data":%s}
                    """.formatted(id, type, RESOURCE, data);
        }

        Event with(String target, String replacement) {
            if (!data.contains(target)) {
                throw new IllegalArgumentException("not in the data: " + target);
            }
            return new Event(topic, type, data.replace(target, replacement));
        }
    }

    private static Event seller(String type, String fields) {
        return new Event("seller.seller-application.events", type, "{" + fields + "}");
    }

    private static Event of(String topic, String type, String fields) {
        return new Event(topic, type, "{" + WAREHOUSE_DATA + "\"sellerId\":\"" + SELLER + "\"," + fields + "}");
    }

    static Event submitted() {
        return seller("seller.SellerApplicationSubmitted.v1", """
                "applicationId":"%s","applicantUserId":"%s","companyName":"Acme Trading","country":"TR",\
                "submittedAt":"2026-12-24T09:00:00.000Z\"""".formatted(RESOURCE, APPLICANT));
    }

    static Event approved() {
        return seller("seller.SellerApplicationApproved.v1", """
                "applicationId":"%s","applicantUserId":"%s","sellerId":"%s","companyName":"Acme Trading",\
                "approvedByUserId":"%s","approvedAt":"2026-12-24T09:00:00.000Z\"""".formatted(RESOURCE, APPLICANT,
                SELLER, UUID.randomUUID()));
    }

    static Event rejected() {
        return seller("seller.SellerApplicationRejected.v1", """
                "applicationId":"%s","applicantUserId":"%s","reason":"The tax number is missing.",\
                "rejectedByUserId":"%s","rejectedAt":"2026-12-24T09:00:00.000Z\"""".formatted(RESOURCE, APPLICANT,
                UUID.randomUUID()));
    }

    static Event received() {
        return of("inbound.inbound-shipment.events", "inbound.InboundShipmentReceived.v1", """
                "shipmentId":"%s","shipmentNumber":"IN-000042","hasDiscrepancy":true,"packagesReceivedCount":1,\
                "lines":[{"sku":"SKU-1","expectedQuantity":5,"receivedQuantity":4}],\
                "receivedByUserId":"x","receivedAt":"2026-12-24T09:00:00.000Z\"""".formatted(RESOURCE));
    }

    static Event completed() {
        return of("inbound.inbound-shipment.events", "inbound.InboundShipmentCompleted.v1", """
                "shipmentId":"%s","shipmentNumber":"IN-000042","lines":[],\
                "completedAt":"2026-12-24T09:00:00.000Z\"""".formatted(RESOURCE));
    }

    static Event lotCreated() {
        return of("inventory.quarantine-lot.events", "inventory.QuarantineLotCreated.v1", """
                "lotId":"%s","lotNumber":"QL-000007","productId":"%s","sku":"SKU-1","trackingMode":"QUANTITY",\
                "quantity":3,"units":[],"sourceType":"INSPECTION","sourceShipmentId":"%s",\
                "sourceShipmentNumber":"IN-000042","reasons":[{"reasonCode":"OTHER","quantity":3,"note":"%s"}],\
                "attachmentIds":[],"createdAt":"2026-12-24T09:00:00.000Z\"""".formatted(RESOURCE,
                UUID.randomUUID(), UUID.randomUUID(), STAFF_NOTE));
    }

    static Event lotDisposed() {
        return of("inventory.quarantine-lot.events", "inventory.QuarantineLotDisposed.v1", """
                "lotId":"%s","lotNumber":"QL-000007","sku":"SKU-1","quantity":3,\
                "disposedByUserId":"x","disposedAt":"2026-12-24T09:00:00.000Z\"""".formatted(RESOURCE));
    }

    static Event adjusted() {
        return of("inventory.stock.events", "inventory.StockAdjusted.v1", """
                "adjustmentId":"%s","productId":"%s","sku":"SKU-1","quantityDelta":-2,"units":[],\
                "reasonCode":"DAMAGED","damageReasonCode":"DEFECTIVE","sellerNote":"Two boxes were crushed.",\
                "adjustedByUserId":"x","adjustedAt":"2026-12-24T09:00:00.000Z\"""".formatted(UUID.randomUUID(),
                RESOURCE));
    }

    static Event lowStock() {
        return of("inventory.stock.events", "inventory.LowStockDetected.v1", """
                "productId":"%s","sku":"SKU-1","totalAvailable":2,"threshold":10,\
                "detectedAt":"2026-12-24T09:00:00.000Z\"""".formatted(RESOURCE));
    }

    static Event onHold() {
        return of("fulfillment.fulfillment-order.events", "fulfillment.FulfillmentOrderPutOnHold.v1", """
                "orderId":"%s","orderNumber":"FO-000009","orderType":"STANDARD","reason":"INSUFFICIENT_STOCK",\
                "shortages":[{"productId":"%s","sku":"SKU-1","requested":5,"availableTotal":1,\
                "reason":"INSUFFICIENT_STOCK"},{"productId":"%s","sku":"SKU-2","requested":2,"availableTotal":0,\
                "reason":"INSUFFICIENT_STOCK"}],"heldAt":"2026-12-24T09:00:00.000Z\"""".formatted(RESOURCE,
                UUID.randomUUID(), UUID.randomUUID()));
    }

    static Event shipped() {
        return of("fulfillment.fulfillment-order.events", "fulfillment.FulfillmentOrderShipped.v1", """
                "orderId":"%s","orderNumber":"FO-000009","orderType":"STANDARD","carrier":"Speedy",\
                "trackingNumber":"TRK-123","unitIds":[],"lines":[],"shippedByUserId":"x",\
                "shippedAt":"2026-12-24T09:00:00.000Z\"""".formatted(RESOURCE));
    }
}
