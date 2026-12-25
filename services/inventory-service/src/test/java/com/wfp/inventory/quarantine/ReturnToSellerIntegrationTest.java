package com.wfp.inventory.quarantine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.wfp.inventory.support.KafkaTestSupport;
import com.wfp.inventory.support.StaffViewTestBase;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;

/**
 * UC-INVENTORY-016 and UC-INVENTORY-017 for return-to-seller orders, through Kafka. The payloads are built as
 * fulfillment-service builds them ({@code OrderEvents.picked/packed/shipped}; the pick list of a return order is
 * exactly its lot).
 */
class ReturnToSellerIntegrationTest extends StaffViewTestBase {

    private static final String TOPIC = "fulfillment.fulfillment-order.events";
    private static final String PICKED = "fulfillment.FulfillmentOrderPicked.v1";
    private static final String PACKED = "fulfillment.FulfillmentOrderPacked.v1";
    private static final String SHIPPED = "fulfillment.FulfillmentOrderShipped.v1";

    @Autowired KafkaTemplate<Object, Object> kafka;

    private UUID location;
    private UUID product;

    @BeforeEach
    void aProduct() {
        location = location(warehouseA, "Q-07");
        product = product("PHONE");
        totals(product, seller, 5, 1, 4, "2026-01-01T00:00:00Z");
    }

    /**
     * UC-016 criteria 4 and 5, UC-017 criteria 1 to 3 and the occupancy criterion of the issue: a serialized lot from
     * pick to shipment, each event delivered twice.
     */
    @Test
    void aSerializedLotGoesBackToTheSeller() throws Exception {
        UUID lot = lot("SERIALIZED", 2);
        List<UUID> units = List.of(quarantinedUnit(lot), quarantinedUnit(lot));
        UUID order = UUID.randomUUID();
        assertOccupancy(2, 1);

        twice(PICKED, order, pickData(order, lot, 2, units));

        assertOccupancy(0, 0);
        assertThat(row(lot)).containsEntry("status", "RETURN_REQUESTED").containsEntry("return_order_id", order)
                .containsEntry("updated_by", null);
        assertThat(row(lot).get("return_picked_at")).isNotNull();
        assertUnits(units, "PICKED", order);
        assertThat(totals()).isEqualTo("5/1/4");
        assertThat(events(lot)).isEmpty();

        twice(PACKED, order, packData(order, lot, units));
        assertUnits(units, "PACKED", order);

        twice(SHIPPED, order, shipData(order, lot, units));

        assertUnits(units, "RETURNED_TO_SELLER", order);
        assertThat(totals()).isEqualTo("5/1/2");
        assertThat(row(lot)).containsEntry("status", "RETURNED").containsEntry("return_carrier", "DHL")
                .containsEntry("return_tracking_number", "T-1");
        assertThat(row(lot).get("returned_at")).isNotNull();
        assertThat(movements(lot)).singleElement().satisfies(m -> assertThat(m)
                .containsEntry("movement_type", "QUARANTINE_RETURNED").containsEntry("quarantined_delta", -2)
                .containsEntry("source_type", "FULFILLMENT_ORDER").containsEntry("source_id", order));
        assertThat(history(units.getFirst())).containsExactly("PICKED", "PACKED", "RETURN_SHIPPED");
        assertThat(events(lot, "inventory.quarantine-lot.events")).singleElement().satisfies(event -> {
            assertThat(event.path("type").asString()).isEqualTo("inventory.QuarantineLotReturned.v1");
            JsonNode data = event.path("data");
            assertThat(data.path("returnOrderId").asString()).isEqualTo(order.toString());
            assertThat(data.path("carrier").asString()).isEqualTo("DHL");
            assertThat(data.path("trackingNumber").asString()).isEqualTo("T-1");
            assertThat(data.path("returnedAt").asString()).isEqualTo("2026-12-25T12:00:00.000Z");
            assertThat(data.path("lotId").asString()).isEqualTo(lot.toString());
            assertThat(data.path("locationCode").asString()).isEqualTo("Q-07");
            assertThat(data.path("quantity").asInt()).isEqualTo(2);
            assertThat(data.path("units").size()).isEqualTo(2);
        });
        assertThat(events(lot, "audit.events")).singleElement().satisfies(event -> {
            JsonNode data = event.path("data");
            assertThat(data.path("action").asString()).isEqualTo("QUARANTINE_RETURNED");
            assertThat(data.path("actorId").asString()).isEqualTo("system:inventory-service");
            assertThat(data.path("warehouseId").asString()).isEqualTo(warehouseA.toString());
            assertThat(data.path("sellerId").asString()).isEqualTo(seller.toString());
            assertThat(data.path("details").propertyNames())
                    .containsExactlyInAnyOrder("lotNumber", "returnOrderId", "carrier", "trackingNumber");
        });
        JsonNode view = body(sellerToken(), "/api/v1/quarantine-lots/{id}", lot);
        assertThat(view.path("status").asString()).isEqualTo("RETURNED");
        assertThat(view.path("returnTrackingNumber").asString()).isEqualTo("T-1");
    }

    /** UC-016 BR-4 and UC-017 A1: a QUANTITY lot stops occupying its location once picked and is closed on shipment. */
    @Test
    void aQuantityLotGoesBackToTheSeller() throws Exception {
        UUID lot = lot("QUANTITY", 3);
        UUID order = UUID.randomUUID();
        assertOccupancy(0, 1);

        processed(send(PICKED, order, pickData(order, lot, 3, List.of())));
        assertOccupancy(0, 0);
        assertThat(totals()).isEqualTo("5/1/4");

        processed(send(PACKED, order, packData(order, lot, List.of())));
        twice(SHIPPED, order, shipData(order, lot, List.of()));

        assertThat(totals()).isEqualTo("5/1/1");
        assertThat(row(lot)).containsEntry("status", "RETURNED");
        assertThat(movements(lot)).hasSize(1);
        assertThat(events(lot)).hasSize(2);
    }

    /**
     * UC-016 E1 and E2, UC-017 E1 and E2, TL-9: out of order, repeated under another event ID, for a lot that does not
     * fit or with other goods than the lot's. All are dead-lettered and change nothing.
     */
    @Test
    void whatDoesNotFitTheLotIsDeadLettered() {
        UUID lot = lot("SERIALIZED", 2);
        List<UUID> units = List.of(quarantinedUnit(lot), quarantinedUnit(lot));
        UUID awaitingDisposal = lot("QUANTITY", 1);
        jdbc.sql("UPDATE quarantine_lot SET status = 'DISPOSAL_REQUESTED', decision = 'DISPOSE', "
                + "return_recipient_name = NULL, return_recipient_phone = NULL, return_recipient_email = NULL, "
                + "return_address_line1 = NULL, return_address_city = NULL, return_address_postal_code = NULL, "
                + "return_address_country = NULL WHERE id = ?").param(awaitingDisposal).update();
        UUID order = UUID.randomUUID();
        String pick = pickData(order, lot, 2, units);
        String ship = shipData(order, lot, units);

        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            assertDeadLettered(dlt,
                    send(SHIPPED, order, ship), // before the pick
                    send(PACKED, order, packData(order, lot, units)),
                    send(PICKED, order, pickData(order, UUID.randomUUID(), 2, units)),
                    send(PICKED, order, pickData(order, awaitingDisposal, 1, List.of())),
                    send(PICKED, order, pick.replace(seller.toString(), UUID.randomUUID().toString())),
                    send(PICKED, order, pickData(order, lot, 1, units)),
                    send(PICKED, order, pickData(order, lot, 2, units.subList(0, 1))),
                    send(PICKED, order, pick.replace(location.toString(), UUID.randomUUID().toString())),
                    send(PICKED, order, pick.replace("\"quarantineLotId\"", "\"other\"")));
            assertThat(row(lot)).containsEntry("return_order_id", null);
            assertUnits(units, "QUARANTINED", null);

            processed(send(PICKED, order, pick));
            UUID otherOrder = UUID.randomUUID();
            assertDeadLettered(dlt,
                    send(PICKED, order, pick), // picked already, under another event ID
                    send(PICKED, otherOrder, pickData(otherOrder, lot, 2, units)),
                    send(SHIPPED, order, ship), // not packed
                    send(SHIPPED, otherOrder, shipData(otherOrder, lot, units)));
            processed(send(PACKED, order, packData(order, lot, units)));
            assertDeadLettered(dlt,
                    send(SHIPPED, order, shipData(order, lot, units.subList(0, 1))),
                    send(SHIPPED, order, shipData(order, lot, List.of(units.getFirst(), units.getFirst()))),
                    send(SHIPPED, order, shipData(order, lot, List.of())),
                    send(SHIPPED, order, ship.replace("\"carrier\"", "\"other\"")));
            assertThat(row(lot)).containsEntry("status", "RETURN_REQUESTED");
            assertUnits(units, "PACKED", order);
            assertThat(totals()).isEqualTo("5/1/4");
            assertThat(movements(lot)).isEmpty();
            assertThat(events(lot)).isEmpty();

            processed(send(SHIPPED, order, ship));
            assertDeadLettered(dlt, send(SHIPPED, order, ship), send(PICKED, order, pick));
        }

        assertThat(totals()).isEqualTo("5/1/2");
        assertThat(events(lot)).hasSize(2);
    }

    private void assertOccupancy(int units, int lots) throws Exception {
        JsonNode occupancy = body(admin(), "/internal/v1/locations/{id}/occupancy", location);
        assertThat(occupancy.path("inventoryUnitCount").asInt()).isEqualTo(units);
        assertThat(occupancy.path("quarantineLotCount").asInt()).isEqualTo(lots);
        assertThat(occupancy.path("occupied").asBoolean()).isEqualTo(units + lots > 0);
    }

    private void assertUnits(List<UUID> units, String status, UUID outboundOrder) {
        assertThat(jdbc.sql("SELECT * FROM inventory_unit WHERE id IN (:ids)").param("ids", units).query()
                .listOfRows()).hasSize(units.size()).allSatisfy(unit -> {
                    assertThat(unit).containsEntry("status", status)
                            .containsEntry("outbound_order_id", outboundOrder);
                    assertThat(unit.get("location_id") == null).isEqualTo(outboundOrder != null);
                });
    }

    private UUID send(UUID eventId, String type, UUID order, String data) {
        kafka.send(TOPIC, order.toString(), """
                {"specversion":"1.0","id":"%s","source":"/fulfillment-service","type":"%s","subject":"%s",
                 "time":"2026-12-25T10:00:00.000Z","datacontenttype":"application/json","sellerid":"%s","data":%s}
                """.formatted(eventId, type, order, seller, data)).join();
        return eventId;
    }

    private UUID send(String type, UUID order, String data) {
        return send(UUID.randomUUID(), type, order, data);
    }

    /** Sends the event, delivers it once more and waits for a later event of the order. */
    private void twice(String type, UUID order, String data) {
        UUID eventId = send(type, order, data);
        send(eventId, type, order, data);
        processed(send("fulfillment.Unknown.v1", order, "{}"));
        assertThat(inbox(eventId)).isEqualTo(1);
    }

    private void processed(UUID eventId) {
        await().atMost(Duration.ofSeconds(30)).until(() -> inbox(eventId) == 1);
    }

    private int inbox(UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM processed_event WHERE event_id = ?").param(eventId)
                .query(Integer.class).single();
    }

    private void assertDeadLettered(KafkaConsumer<String, String> dlt, UUID... eventIds) {
        var values = new ArrayList<String>();
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            dlt.poll(Duration.ofMillis(200)).forEach(r -> values.add(r.value()));
            for (UUID eventId : eventIds) {
                assertThat(values).anyMatch(value -> value.contains(eventId.toString()));
            }
        });
        for (UUID eventId : eventIds) {
            assertThat(inbox(eventId)).isZero();
        }
    }

    private String pickData(UUID order, UUID lot, int quantity, List<UUID> units) {
        var picked = List.of(Map.of("productId", product, "locationId", location, "quantity", quantity,
                "unitIds", units));
        return data(order, lot, "\"picked\":" + json.writeValueAsString(picked) + ",\"pickedByUserId\":\""
                + UUID.randomUUID() + "\",\"pickedAt\":\"2026-12-25T10:00:00.000Z\"");
    }

    private String packData(UUID order, UUID lot, List<UUID> units) {
        return data(order, lot, "\"unitIds\":" + json.writeValueAsString(units)
                + ",\"parcel\":{\"weightGrams\":500,\"lengthMm\":100,\"widthMm\":100,\"heightMm\":100},"
                + "\"attachmentIds\":[],\"packedByUserId\":\"" + UUID.randomUUID()
                + "\",\"packedAt\":\"2026-12-25T11:00:00.000Z\"");
    }

    private String shipData(UUID order, UUID lot, List<UUID> units) {
        return data(order, lot, "\"carrier\":\"DHL\",\"trackingNumber\":\"T-1\",\"unitIds\":"
                + json.writeValueAsString(units) + ",\"lines\":[{\"productId\":\"" + product
                + "\",\"quantity\":2}],\"shippedByUserId\":\"" + UUID.randomUUID()
                + "\",\"shippedAt\":\"2026-12-25T12:00:00.000Z\"");
    }

    private String data(UUID order, UUID lot, String fields) {
        return """
                {"orderId":"%s","orderNumber":"RS-00000001","sellerId":"%s","orderType":"RETURN_TO_SELLER",
                 "quarantineLotId":"%s","warehouseId":"%s",%s}""".formatted(order, seller, lot, warehouseA, fields);
    }

    private UUID lot(String trackingMode, int quantity) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO quarantine_lot (id, lot_number, seller_id, product_id, sku, tracking_mode,
                            warehouse_id, location_id, quantity, source_type, source_shipment_id,
                            source_shipment_number, source_shipment_line_id, status, decision, decided_at,
                            decided_by, return_recipient_name, return_recipient_phone, return_recipient_email,
                            return_address_line1, return_address_city, return_address_postal_code,
                            return_address_country, version)
                        VALUES (?, 'QL-' || lpad(nextval('quarantine_lot_number_seq')::text, 8, '0'), ?, ?, 'PHONE',
                            ?, ?, ?, ?, 'INSPECTION', ?, 'IN-00000007', ?, 'RETURN_REQUESTED', 'RETURN_TO_SELLER',
                            now(), ?, 'Sam Seller', '+4930123456', 'sam@example.com', 'Main St 1', 'Berlin', '10115',
                            'DE', 1)""")
                .params(id, seller, product, trackingMode, warehouseA, location, quantity, UUID.randomUUID(),
                        UUID.randomUUID(), UUID.randomUUID())
                .update();
        return id;
    }

    private UUID quarantinedUnit(UUID lot) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO inventory_unit (id, barcode, seller_id, product_id, warehouse_id, location_id,
                            status, quarantine_lot_id, quarantine_reason_code, source_shipment_id)
                        VALUES (?, ?, ?, ?, ?, ?, 'QUARANTINED', ?, 'DEFECTIVE', ?)""")
                .params(id, barcode(), seller, product, warehouseA, location, lot, UUID.randomUUID())
                .update();
        return id;
    }

    private Map<String, Object> row(UUID lot) {
        return jdbc.sql("SELECT * FROM quarantine_lot WHERE id = ?").param(lot).query().singleRow();
    }

    private String totals() {
        return jdbc.sql("SELECT on_hand || '/' || reserved || '/' || quarantined FROM product_stock "
                + "WHERE product_id = ?").param(product).query(String.class).single();
    }

    private List<Map<String, Object>> movements(UUID lot) {
        return jdbc.sql("SELECT * FROM stock_movement WHERE quarantine_lot_id = ?").param(lot).query().listOfRows();
    }

    private List<String> history(UUID unit) {
        return jdbc.sql("SELECT cause FROM inventory_unit_history WHERE unit_id = ? ORDER BY occurred_at")
                .param(unit).query(String.class).list();
    }

    private List<JsonNode> events(UUID lot) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ?").param(lot.toString())
                .query(String.class).list().stream().map(json::readTree).toList();
    }

    private List<JsonNode> events(UUID lot, String topic) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? AND topic = ?")
                .params(lot.toString(), topic).query(String.class).list().stream().map(json::readTree).toList();
    }
}
