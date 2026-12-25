package com.wfp.inventory.quarantine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.wfp.inventory.support.KafkaTestSupport;
import com.wfp.inventory.support.SellerViewTestBase;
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

/** UC-INVENTORY-012, through Kafka. The event type and shape are those of inbound-service (events.md). */
class QuarantineLotListenerIntegrationTest extends SellerViewTestBase {

    private static final String TOPIC = "inbound.inbound-shipment.events";
    private static final String INSPECTED = "inbound.InboundShipmentInspected.v1";
    private static final String PUT_AWAY = "inbound.InboundPutAwayRecorded.v1";

    @Autowired KafkaTemplate<Object, Object> kafka;

    private final UUID warehouse = UUID.randomUUID();
    private final UUID shipment = UUID.randomUUID();
    private UUID location;

    @BeforeEach
    void quarantineLocation() {
        location = location(warehouse, "Q-01");
    }

    /** Criterion 1: one lot per rejected line with its quantity, reasons and photos; accepted lines make none. */
    @Test
    void twoRejectedLinesMakeTwoLots() {
        UUID mug = product("MUG");
        UUID cup = product("CUP");
        UUID fine = product("FINE");
        UUID photo1 = UUID.randomUUID();
        UUID photo2 = UUID.randomUUID();

        processed(send(event(location,
                line(mug, "MUG", "QUANTITY", 3, "",
                        reason("DAMAGED", 2, "cracked") + "," + reason("OTHER", 1, "smells"), photo1 + "," + photo2),
                line(cup, "CUP", "QUANTITY", 4, "", reason("EXPIRED", 4, null), ""),
                line(fine, "FINE", "QUANTITY", 0, "", "", ""))));

        List<Map<String, Object>> lots = lots();
        assertThat(lots).hasSize(2).allSatisfy(lot -> assertThat(lot)
                .containsEntry("status", "AWAITING_DECISION").containsEntry("source_type", "INSPECTION")
                .containsEntry("source_shipment_id", shipment)
                .containsEntry("source_shipment_number", "IN-00000001")
                .containsEntry("warehouse_id", warehouse).containsEntry("location_id", location)
                .containsEntry("decision", null).containsEntry("created_by", null));
        assertThat(lots).extracting(l -> l.get("lot_number")).doesNotHaveDuplicates()
                .allSatisfy(n -> assertThat((String) n).matches("QL-[0-9]{8}"));
        Map<String, Object> mugLot = lot(mug);
        assertThat(mugLot).containsEntry("quantity", 3).containsEntry("sku", "MUG");
        assertThat(jdbc.sql("""
                        SELECT reason_code || ':' || quantity || ':' || note FROM quarantine_lot_reason
                        WHERE lot_id = ? ORDER BY reason_code""").param(mugLot.get("id")).query(String.class).list())
                .containsExactly("DAMAGED:2:cracked", "OTHER:1:smells");
        assertThat(jdbc.sql("SELECT attachment_id FROM quarantine_lot_attachment WHERE lot_id = ? ORDER BY position")
                .param(mugLot.get("id")).query(UUID.class).list()).containsExactly(photo1, photo2);
        assertThat(lot(cup)).containsEntry("quantity", 4);
    }

    /** Criterion 3 and BR-2: only quarantined goes up; nothing becomes stock that could be reserved. */
    @Test
    void theQuarantinedTotalRisesAndNothingBecomesAvailable() throws Exception {
        UUID mug = product("MUG");
        totals(mug, seller, 10, 2, 1, "2026-01-01T00:00:00Z");

        processed(send(event(location, line(mug, "MUG", "QUANTITY", 3, "", reason("DAMAGED", 3, null), ""))));

        assertThat(total(mug)).containsEntry("on_hand", 10).containsEntry("reserved", 2)
                .containsEntry("available", 8).containsEntry("quarantined", 4);
        assertThat(count("SELECT count(*) FROM stock_item WHERE product_id = ?", mug)).isZero();
        JsonNode summary = body(sellerToken(), "/api/v1/stock-summaries/{id}", mug);
        assertThat(summary.path("quarantined").asInt()).isEqualTo(4);
        assertThat(summary.path("available").asInt()).isEqualTo(8);
        assertThat(jdbc.sql("SELECT * FROM stock_movement WHERE product_id = ?").param(mug).query().listOfRows())
                .singleElement().satisfies(m -> assertThat(m).containsEntry("movement_type", "QUARANTINE_IN")
                        .containsEntry("quarantined_delta", 3).containsEntry("on_hand_delta", 0)
                        .containsEntry("stock_item_id", null).containsEntry("quarantine_lot_id", lot(mug).get("id"))
                        .containsEntry("source_type", "INBOUND_SHIPMENT").containsEntry("source_id", shipment));
    }

    /** Criterion 2 and BR-4: the units keep ID, barcode and serial of the event and are QUARANTINED. */
    @Test
    void serializedRejectedUnitsAreCreatedAsQuarantined() {
        UUID phone = product(seller, "PHONE", "Phone", "SERIALIZED", true);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        String barcode1 = barcode();
        String barcode2 = barcode();

        processed(send(event(location, line(phone, "PHONE", "SERIALIZED", 2,
                "{\"unitId\":\"%s\",\"barcode\":\"%s\",\"manufacturerSerial\":\"SN-9\",\"reasonCode\":\"DEFECTIVE\"},"
                        .formatted(first, barcode1) + "{\"unitId\":\"%s\",\"barcode\":\"%s\"}".formatted(second,
                        barcode2), reason("DEFECTIVE", 2, null), ""))));

        Object lotId = lot(phone).get("id");
        assertThat(jdbc.sql("""
                        SELECT id::text || ' ' || barcode || ' ' || coalesce(manufacturer_serial, '-') || ' '
                               || coalesce(quarantine_reason_code, '-') || ' ' || status
                        FROM inventory_unit WHERE quarantine_lot_id = ? AND location_id = ?
                            AND source_shipment_id = ?""").params(lotId, location, shipment).query(String.class).list())
                .containsExactlyInAnyOrder(first + " " + barcode1 + " SN-9 DEFECTIVE QUARANTINED",
                        second + " " + barcode2 + " - - QUARANTINED");
        assertThat(jdbc.sql("""
                        SELECT h.cause || ' ' || h.to_status || ' ' || (h.from_status IS NULL)
                        FROM inventory_unit_history h JOIN inventory_unit u ON u.id = h.unit_id
                        WHERE u.quarantine_lot_id = ?""").param(lotId).query(String.class).list())
                .containsExactly("INSPECTION_REJECTED QUARANTINED true", "INSPECTION_REJECTED QUARANTINED true");
        assertThat(total(phone)).containsEntry("quarantined", 2).containsEntry("on_hand", 0);
    }

    /** Criterion 6: event (events.md; activity-service reads it) and audit entry, through the outbox. */
    @Test
    void publishesTheLotEventAndTheAuditEntry() {
        UUID phone = product(seller, "PHONE", "Phone", "SERIALIZED", true);
        UUID unit = UUID.randomUUID();
        String barcode = barcode();
        UUID photo = UUID.randomUUID();

        try (var lotEvents = KafkaTestSupport.consumer(kafkaBootstrapServers(), "inventory.quarantine-lot.events")) {
            processed(send(event(location, line(phone, "PHONE", "SERIALIZED", 1,
                    "{\"unitId\":\"%s\",\"barcode\":\"%s\"}".formatted(unit, barcode),
                    reason("OTHER", 1, "odd"), photo.toString()))));
            var lot = lot(phone);
            String lotId = lot.get("id").toString();
            var records = new ArrayList<String>();
            var keys = new ArrayList<String>();
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                KafkaTestSupport.poll(lotEvents, 1, Duration.ofMillis(200)).stream()
                        .filter(r -> r.key().equals(lotId)).forEach(r -> {
                            keys.add(r.key());
                            records.add(r.value());
                        });
                return !records.isEmpty();
            });

            JsonNode envelope = json.readTree(records.getFirst());
            assertThat(envelope.path("type").asString()).isEqualTo("inventory.QuarantineLotCreated.v1");
            assertThat(envelope.path("subject").asString()).isEqualTo(lotId);
            assertThat(envelope.path("sellerid").asString()).isEqualTo(seller.toString());
            JsonNode data = envelope.path("data");
            assertThat(data.propertyNames()).containsExactlyInAnyOrder("lotId", "lotNumber", "sellerId", "warehouseId",
                    "locationId", "locationCode", "productId", "sku", "trackingMode", "quantity", "units",
                    "sourceType", "sourceShipmentId", "sourceShipmentNumber", "reasons", "attachmentIds", "createdAt");
            assertThat(data.path("lotId").asString()).isEqualTo(lotId);
            assertThat(data.path("lotNumber").asString()).isEqualTo(lot.get("lot_number"));
            assertThat(data.path("sku").asString()).isEqualTo("PHONE");
            assertThat(data.path("quantity").isInt()).isTrue();
            assertThat(data.path("locationCode").asString()).isEqualTo("Q-01");
            assertThat(data.path("sourceType").asString()).isEqualTo("INSPECTION");
            assertThat(data.path("sourceShipmentNumber").asString()).isEqualTo("IN-00000001");
            assertThat(data.path("units").get(0).path("barcode").asString()).isEqualTo(barcode);
            assertThat(data.path("reasons").get(0).path("note").asString()).isEqualTo("odd");
            assertThat(data.path("attachmentIds").get(0).asString()).isEqualTo(photo.toString());
            assertThat(data.path("createdAt").asString()).matches(".*T.*\\.\\d{3}Z");

            List<JsonNode> audits = outbox(lotId, "audit.events");
            assertThat(audits).singleElement().satisfies(a -> {
                JsonNode entry = a.path("data");
                assertThat(entry.path("action").asString()).isEqualTo("QUARANTINE_LOT_CREATED");
                assertThat(entry.path("actorId").asString()).isEqualTo("system:inventory-service");
                assertThat(entry.path("actorRoles").get(0).asString()).isEqualTo("SYSTEM");
                assertThat(entry.path("sellerId").asString()).isEqualTo(seller.toString());
                assertThat(entry.path("warehouseId").asString()).isEqualTo(warehouse.toString());
                assertThat(entry.path("details").propertyNames()).containsExactlyInAnyOrder("lotNumber", "sku", "quantity",
                        "sourceType", "sourceShipmentNumber");
            });
        }
    }

    /** A1: nothing rejected, only the inbox row. */
    @Test
    void anInspectionWithoutRejectionsOnlyWritesTheInbox() {
        UUID mug = product("MUG");
        long before = outboxRows();

        processed(send(event(null, line(mug, "MUG", "QUANTITY", 0, "", "", ""))));

        assertThat(lots()).isEmpty();
        assertThat(total(mug)).isNull();
        assertThat(outboxRows()).isEqualTo(before);
    }

    /** Criterion 4, A2 and BR-5: a redelivery and a replay after the inbox purge create nothing a second time. */
    @Test
    void theSameInspectionTwiceMakesOneLot() {
        UUID phone = product(seller, "PHONE", "Phone", "SERIALIZED", true);
        String data = event(location, line(phone, "PHONE", "SERIALIZED", 1,
                "{\"unitId\":\"%s\",\"barcode\":\"%s\"}".formatted(UUID.randomUUID(), barcode()),
                reason("DAMAGED", 1, null), ""));
        UUID eventId = UUID.randomUUID();
        send(eventId, INSPECTED, data);
        processed(send(eventId, INSPECTED, data));
        // another event ID for the same line, as if the inbox row had been purged
        processed(send(data));

        assertThat(lots()).singleElement();
        assertThat(total(phone)).containsEntry("quarantined", 1);
        assertThat(count("SELECT count(*) FROM outbox_event WHERE subject = ?", lot(phone).get("id").toString()))
                .isEqualTo(2);
        assertThat(count("SELECT count(*) FROM stock_movement WHERE product_id = ?", phone)).isEqualTo(1);
    }

    /** The product details may arrive later: SKU and tracking mode come with the event. */
    @Test
    void aProductThatIsNotKnownYetStillGetsItsLot() {
        UUID unknown = UUID.randomUUID();

        processed(send(event(location, line(unknown, "NEW", "QUANTITY", 2, "", reason("DAMAGED", 2, null), ""))));

        assertThat(lot(unknown)).containsEntry("sku", "NEW").containsEntry("seller_id", seller);
        assertThat(total(unknown)).containsEntry("seller_id", seller).containsEntry("quarantined", 2);
    }

    /** Both events of one shipment on the one listener: put away adds sellable stock next to the lot. */
    @Test
    void putAwayOfTheSameShipmentFollowsTheInspection() {
        UUID mug = product("MUG");
        UUID storage = location(warehouse, "A-01", "STORAGE");

        send(event(location, line(mug, "MUG", "QUANTITY", 1, "", reason("DAMAGED", 1, null), "")));
        processed(send(UUID.randomUUID(), PUT_AWAY, """
                {"shipmentId":"%s","shipmentNumber":"IN-00000001","sellerId":"%s","warehouseId":"%s",
                 "items":[{"productId":"%s","trackingMode":"QUANTITY","locationId":"%s","quantity":5,"units":[]}],
                 "recordedAt":"2026-12-01T11:00:00.000Z"}""".formatted(shipment, seller, warehouse, mug, storage)));

        assertThat(total(mug)).containsEntry("on_hand", 5).containsEntry("available", 5)
                .containsEntry("quarantined", 1);
    }

    /** Criterion 5 and E1: an unknown quarantine location is tried 3 times, then dead-lettered, without any lot. */
    @Test
    void anUnknownQuarantineLocationIsRetriedThenDeadLettered() {
        UUID mug = product("MUG");
        try (var dlt = deadLetters()) {
            long start = System.nanoTime();
            UUID eventId = send(event(UUID.randomUUID(),
                    line(mug, "MUG", "QUANTITY", 1, "", reason("DAMAGED", 1, null), "")));
            awaitDeadLettered(dlt, eventId);

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThan(Duration.ofMillis(2_900));
            assertThat(inbox(eventId)).isZero();
        }
        assertThat(lots()).isEmpty();
        assertThat(total(mug)).isNull();
    }

    /** E2: an existing barcode, a foreign product or location and a bad payload dead-letter the whole event. */
    @Test
    void unusableEventsLeaveNothingBehind() {
        UUID phone = product(seller, "PHONE", "Phone", "SERIALIZED", true);
        UUID mug = product("MUG");
        UUID foreign = product(UUID.randomUUID(), "X", "X", "QUANTITY", true);
        UUID foreignLocation = location(UUID.randomUUID(), "Q-09");
        String existing = barcode();
        unit(seller, phone, existing, "AVAILABLE", "2026-01-01T00:00:00Z");
        String mugLine = line(mug, "MUG", "QUANTITY", 1, "", reason("DAMAGED", 1, null), "");

        try (var dlt = deadLetters()) {
            UUID[] bad = {
                    // the first line is fine: its lot must go with the rest of the event
                    send(event(location, mugLine, line(phone, "PHONE", "SERIALIZED", 1,
                            "{\"unitId\":\"%s\",\"barcode\":\"%s\"}".formatted(UUID.randomUUID(), existing),
                            reason("DAMAGED", 1, null), ""))),
                    send(event(location, line(phone, "PHONE", "SERIALIZED", 1, "", reason("DAMAGED", 1, null), ""))),
                    send(event(location, line(foreign, "X", "QUANTITY", 1, "", reason("DAMAGED", 1, null), ""))),
                    send(event(foreignLocation, mugLine)),
                    send(event(location, line(mug, "MUG", "QUANTITY", 1, "", reason("BROKEN", 1, null), ""))),
            };
            awaitDeadLettered(dlt, bad);

            for (UUID eventId : bad) {
                assertThat(inbox(eventId)).isZero();
            }
        }
        assertThat(lots()).isEmpty();
        assertThat(total(mug)).isNull();
    }

    private UUID location(UUID warehouseId, String code) {
        return location(warehouseId, code, "QUARANTINE");
    }

    private UUID location(UUID warehouseId, String code, String type) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO location_summary (location_id, warehouse_id, code, type, active, source_version)
                        VALUES (?, ?, ?, ?, true, 1)""")
                .params(id, warehouseId, code, type).update();
        return id;
    }

    private static String reason(String code, int quantity, String note) {
        return "{\"reasonCode\":\"%s\",\"quantity\":%d%s}".formatted(code, quantity,
                note == null ? "" : ",\"note\":\"" + note + "\"");
    }

    private static String line(UUID productId, String sku, String mode, int rejected, String units, String reasons,
                               String photos) {
        String ids = photos.isEmpty() ? "" : "\"" + photos.replace(",", "\",\"") + "\"";
        return """
                {"lineId":"%s","productId":"%s","sku":"%s","trackingMode":"%s","acceptedQuantity":1,
                 "rejectedQuantity":%d,"acceptedUnits":[],"rejectedUnits":[%s],"rejections":[%s],
                 "attachmentIds":[%s]}""".formatted(UUID.randomUUID(), productId, sku, mode, rejected, units,
                reasons, ids);
    }

    private String event(UUID quarantineLocation, String... lines) {
        return """
                {"shipmentId":"%s","shipmentNumber":"IN-00000001","sellerId":"%s","warehouseId":"%s",
                 "lines":[%s],%s"inspectedByUserId":"%s","inspectedAt":"2026-12-01T10:00:00.000Z"}"""
                .formatted(shipment, seller, warehouse, String.join(",", lines),
                        quarantineLocation == null ? "" : "\"quarantineLocationId\":\"" + quarantineLocation + "\",",
                        UUID.randomUUID());
    }

    private UUID send(String data) {
        return send(UUID.randomUUID(), INSPECTED, data);
    }

    private UUID send(UUID eventId, String type, String data) {
        kafka.send(TOPIC, shipment.toString(), """
                {"specversion":"1.0","id":"%s","source":"/inbound-service","type":"%s","subject":"%s",
                 "time":"2026-12-01T10:00:00.000Z","datacontenttype":"application/json","sellerid":"%s","data":%s}
                """.formatted(eventId, type, shipment, seller, data)).join();
        return eventId;
    }

    private void processed(UUID eventId) {
        await().atMost(Duration.ofSeconds(30)).until(() -> inbox(eventId) == 1);
    }

    private int inbox(UUID eventId) {
        return count("SELECT count(*) FROM processed_event WHERE event_id = ?", eventId);
    }

    private int count(String sql, Object param) {
        return jdbc.sql(sql).param(param).query(Integer.class).single();
    }

    private long outboxRows() {
        return jdbc.sql("SELECT coalesce(max(seq), 0) FROM outbox_event").query(Long.class).single();
    }

    private List<JsonNode> outbox(String subject, String topic) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? AND topic = ?")
                .params(subject, topic).query(String.class).list().stream().map(json::readTree).toList();
    }

    private List<Map<String, Object>> lots() {
        return jdbc.sql("SELECT * FROM quarantine_lot WHERE seller_id = ?").param(seller).query().listOfRows();
    }

    private Map<String, Object> lot(UUID productId) {
        return jdbc.sql("SELECT * FROM quarantine_lot WHERE product_id = ?").param(productId).query().singleRow();
    }

    private Map<String, Object> total(UUID productId) {
        return jdbc.sql("SELECT * FROM product_stock WHERE product_id = ?").param(productId).query().listOfRows()
                .stream().findFirst().orElse(null);
    }

    private KafkaConsumer<String, String> deadLetters() {
        return KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt");
    }

    /** The topic is shared by all tests, so records are collected until each expected one is among them. */
    private static void awaitDeadLettered(KafkaConsumer<String, String> consumer, UUID... eventIds) {
        var values = new ArrayList<String>();
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            consumer.poll(Duration.ofMillis(200)).forEach(r -> values.add(r.value()));
            for (UUID eventId : eventIds) {
                assertThat(values).anyMatch(value -> value.contains(eventId.toString()));
            }
        });
    }
}
