package com.wfp.inventory.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.wfp.inventory.support.IntegrationTestBase;
import com.wfp.inventory.support.KafkaTestSupport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;

/** UC-INVENTORY-013, through Kafka. The event type is copied from architecture/services/events.md. */
class PutAwayListenerIntegrationTest extends IntegrationTestBase {

    private static final String TOPIC = "inbound.inbound-shipment.events";
    private static final String TYPE = "inbound.InboundPutAwayRecorded.v1";

    @Autowired KafkaTemplate<Object, Object> kafka;
    @Autowired JdbcClient jdbc;

    private final UUID seller = UUID.randomUUID();
    private final UUID warehouse = UUID.randomUUID();
    private final UUID shipment = UUID.randomUUID();
    private UUID product;
    private UUID location;

    @BeforeEach
    void readModels() {
        product = product(seller, "QUANTITY");
        location = location(warehouse);
    }

    /** UC-INVENTORY-013 criterion 1: stock item and product total go up by the quantity. */
    @Test
    void aQuantityPutAwayAddsStockAtTheLocationAndToTheTotal() {
        processed(send(event(item(product, "QUANTITY", location, 10))));

        assertThat(stockItem(location, product)).containsEntry("seller_id", seller)
                .containsEntry("warehouse_id", warehouse).containsEntry("tracking_mode", "QUANTITY")
                .containsEntry("on_hand", 10).containsEntry("reserved", 0).containsEntry("available", 10);
        assertThat(total(product)).containsEntry("seller_id", seller).containsEntry("on_hand", 10)
                .containsEntry("available", 10).containsEntry("reserved", 0).containsEntry("created_by", null);
        assertThat(movements(product)).singleElement().satisfies(m -> assertThat(m)
                .containsEntry("movement_type", "PUT_AWAY").containsEntry("on_hand_delta", 10)
                .containsEntry("source_type", "INBOUND_SHIPMENT").containsEntry("source_id", shipment)
                .containsEntry("location_id", location).containsEntry("created_by", null));
        assertThat(units(product)).isEmpty();
    }

    /** UC-INVENTORY-013 criterion 2 and BR-2: one AVAILABLE unit per entry, onHand equals the units there. */
    @Test
    void aSerializedPutAwayCreatesAvailableUnits() {
        UUID serialized = product(seller, "SERIALIZED");
        List<Unit> units = List.of(Unit.random(), Unit.random(), new Unit(UUID.randomUUID(), barcode(), null));

        processed(send(event(item(serialized, "SERIALIZED", location, 3, units))));

        assertThat(stockItem(location, serialized)).containsEntry("on_hand", 3).containsEntry("available", 3);
        assertThat(total(serialized)).containsEntry("on_hand", 3);
        assertThat(units(serialized)).hasSize(3).allSatisfy(u -> assertThat(u)
                .containsEntry("status", "AVAILABLE").containsEntry("location_id", location)
                .containsEntry("warehouse_id", warehouse).containsEntry("seller_id", seller)
                .containsEntry("source_shipment_id", shipment));
        assertThat(units(serialized)).extracting(u -> u.get("id"), u -> u.get("barcode"),
                        u -> u.get("manufacturer_serial"))
                .containsExactlyInAnyOrderElementsOf(units.stream()
                        .map(u -> org.assertj.core.api.Assertions.tuple(u.id(), u.barcode(), u.serial())).toList());
        assertThat(jdbc.sql("""
                        SELECT h.* FROM inventory_unit_history h JOIN inventory_unit u ON u.id = h.unit_id
                        WHERE u.product_id = ?""").param(serialized).query().listOfRows())
                .hasSize(3).allSatisfy(h -> assertThat(h).containsEntry("from_status", null)
                        .containsEntry("to_status", "AVAILABLE").containsEntry("cause", "PUT_AWAY")
                        .containsEntry("cause_id", shipment).containsEntry("location_id", location));
        assertConsistent(serialized);
    }

    /** UC-INVENTORY-013 A1: several items and several put aways; the totals are the sum of the locations. */
    @Test
    void severalItemsAndPutAwaysAccumulate() {
        UUID other = location(warehouse);
        UUID serialized = product(seller, "SERIALIZED");

        processed(send(event(item(product, "QUANTITY", location, 4), item(product, "QUANTITY", other, 6),
                item(serialized, "SERIALIZED", location, 1, List.of(Unit.random())))));
        processed(send(event(item(product, "QUANTITY", location, 1), item(product, "QUANTITY", location, 2),
                item(serialized, "SERIALIZED", location, 1, List.of(Unit.random())))));

        assertThat(stockItem(location, product)).containsEntry("on_hand", 7);
        assertThat(stockItem(other, product)).containsEntry("on_hand", 6);
        assertThat(total(product)).containsEntry("on_hand", 13).containsEntry("available", 13);
        assertThat(stockItem(location, serialized)).containsEntry("on_hand", 2);
        assertThat(movements(product)).hasSize(4);
        assertConsistent(product);
        assertConsistent(serialized);
    }

    /** UC-INVENTORY-013 criterion 3: a redelivery of the same event changes nothing. */
    @Test
    void reprocessingTheSameEventChangesNothing() {
        UUID serialized = product(seller, "SERIALIZED");
        String data = event(item(product, "QUANTITY", location, 5),
                item(serialized, "SERIALIZED", location, 1, List.of(Unit.random())));
        UUID eventId = UUID.randomUUID();
        send(eventId, TYPE, data);
        send(eventId, TYPE, data);
        // same partition and key: once this one is processed, both deliveries above are done
        processed(send(event(item(product, "QUANTITY", location(warehouse), 1))));

        assertThat(stockItem(location, product)).containsEntry("on_hand", 5);
        assertThat(total(product)).containsEntry("on_hand", 6);
        assertThat(units(serialized)).hasSize(1);
        assertThat(movements(product)).hasSize(2);
        assertThat(inbox(eventId)).isEqualTo(1);
    }

    /** UC-INVENTORY-013 criterion 5 and BR-3: no audit event (and no other event) for a put away. */
    @Test
    void noAuditEventIsWritten() {
        long before = outboxRows();

        processed(send(event(item(product, "QUANTITY", location, 1))));

        assertThat(outboxRows()).isEqualTo(before);
    }

    @Test
    void otherShipmentEventsAreIgnored() {
        UUID ignored = send(UUID.randomUUID(), "inbound.InboundShipmentReceived.v1", "{}");
        processed(send(event(item(product, "QUANTITY", location, 1))));

        assertThat(inbox(ignored)).isZero();
    }

    /** UC-INVENTORY-013 E1 and TL-9: an unknown location or product is tried 3 times, then dead-lettered. */
    @Test
    void anUnknownLocationOrProductIsRetriedThenDeadLettered() {
        try (var dlt = deadLetters()) {
            long start = System.nanoTime();
            UUID noLocation = send(event(item(product, "QUANTITY", UUID.randomUUID(), 1)));
            awaitDeadLettered(dlt, noLocation);
            // backoff of 1 s and 2 s between the three attempts
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThan(Duration.ofMillis(2_900));

            start = System.nanoTime();
            UUID unknown = UUID.randomUUID();
            UUID noProduct = send(event(item(product, "QUANTITY", location, 1),
                    item(unknown, "QUANTITY", location, 1)));
            awaitDeadLettered(dlt, noProduct);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThan(Duration.ofMillis(2_900));

            assertThat(inbox(noLocation) + inbox(noProduct)).isZero();
            assertThat(total(product)).isNull();
            assertThat(total(unknown)).isNull();
        }
    }

    /** UC-INVENTORY-013 E2: a unit ID or barcode that exists already; the whole event is rolled back. */
    @Test
    void anExistingUnitIdOrBarcodeDeadLettersTheWholeEvent() {
        UUID serialized = product(seller, "SERIALIZED");
        Unit existing = Unit.random();
        processed(send(event(item(serialized, "SERIALIZED", location, 1, List.of(existing)))));

        try (var dlt = deadLetters()) {
            UUID sameId = send(event(item(product, "QUANTITY", location, 3), item(serialized, "SERIALIZED", location,
                    1, List.of(new Unit(existing.id(), barcode(), null)))));
            UUID sameBarcode = send(event(item(serialized, "SERIALIZED", location, 2,
                    List.of(Unit.random(), new Unit(UUID.randomUUID(), existing.barcode(), null)))));
            awaitDeadLettered(dlt, sameId, sameBarcode);

            assertThat(inbox(sameId) + inbox(sameBarcode)).isZero();
        }
        assertThat(total(product)).isNull();
        assertThat(stockItem(location, serialized)).containsEntry("on_hand", 1);
        assertThat(units(serialized)).hasSize(1);
        assertConsistent(serialized);
    }

    /** UC-INVENTORY-013 validations and TL-9: what can never be applied goes to the DLT; later events are handled. */
    @Test
    void unusableEventsAreDeadLettered() {
        processed(send(event(item(product, "QUANTITY", location, 1))));
        UUID foreignProduct = product(UUID.randomUUID(), "QUANTITY");
        UUID foreignLocation = location(UUID.randomUUID());
        String valid = event(item(product, "QUANTITY", location, 2));

        try (var dlt = deadLetters()) {
            UUID[] bad = {
                    send(event(item(product, "QUANTITY", location, 0))),
                    send(event(item(product, "SERIALIZED", location, 2, List.of(Unit.random())))),
                    send(valid.replace("\"QUANTITY\"", "\"BOX\"")),
                    send(valid.replace("\"quantity\"", "\"other\"")),
                    send(valid.replace("\"recordedAt\"", "\"other\"")),
                    send(event()),
                    send(event(item(foreignProduct, "QUANTITY", location, 1))),
                    send(event(item(product, "QUANTITY", foreignLocation, 1))),
                    // the stock item at this location is a QUANTITY one
                    send(event(item(product, "SERIALIZED", location, 1, List.of(Unit.random())))),
            };
            awaitDeadLettered(dlt, bad);

            for (UUID eventId : bad) {
                assertThat(inbox(eventId)).isZero();
            }
        }
        processed(send(valid));
        assertThat(total(product)).containsEntry("on_hand", 3);
        assertThat(units(product)).isEmpty();
    }

    /** Acceptance criterion: onHand equals the units at each location, and the total equals the sum of the items. */
    private void assertConsistent(UUID productId) {
        assertThat(jdbc.sql("""
                        SELECT count(*) FROM stock_item s
                        WHERE s.product_id = ? AND s.tracking_mode = 'SERIALIZED' AND s.on_hand <> (
                            SELECT count(*) FROM inventory_unit u WHERE u.product_id = s.product_id
                                AND u.location_id = s.location_id AND u.status IN ('AVAILABLE', 'RESERVED'))
                        """).param(productId).query(Long.class).single()).isZero();
        assertThat(total(productId).get("on_hand")).isEqualTo(jdbc
                .sql("SELECT sum(on_hand)::int FROM stock_item WHERE product_id = ?").param(productId)
                .query(Integer.class).single());
    }

    private UUID product(UUID sellerId, String trackingMode) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO product_summary (product_id, seller_id, sku, name, tracking_mode, active,
                                                     tracking_mode_locked, source_version)
                        VALUES (?, ?, 'SKU', 'Mug', ?, true, true, 1)""")
                .params(id, sellerId, trackingMode).update();
        return id;
    }

    private UUID location(UUID warehouseId) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO location_summary (location_id, warehouse_id, code, type, active, source_version)
                        VALUES (?, ?, 'A-01', 'STORAGE', true, 1)""")
                .params(id, warehouseId).update();
        return id;
    }

    private record Unit(UUID id, String barcode, String serial) {

        static Unit random() {
            return new Unit(UUID.randomUUID(), PutAwayListenerIntegrationTest.barcode(), "SN-" + UUID.randomUUID());
        }
    }

    private static String barcode() {
        return "IU%010d".formatted(ThreadLocalRandom.current().nextLong(10_000_000_000L));
    }

    private static String item(UUID productId, String mode, UUID locationId, int quantity) {
        return item(productId, mode, locationId, quantity, List.of());
    }

    private static String item(UUID productId, String mode, UUID locationId, int quantity, List<Unit> units) {
        var entries = units.stream().map(u -> "{\"unitId\":\"%s\",\"barcode\":\"%s\"%s}".formatted(u.id(), u.barcode(),
                u.serial() == null ? "" : ",\"manufacturerSerial\":\"" + u.serial() + "\"")).toList();
        return """
                {"productId":"%s","trackingMode":"%s","locationId":"%s","quantity":%d,"units":[%s]}"""
                .formatted(productId, mode, locationId, quantity, String.join(",", entries));
    }

    private String event(String... items) {
        return """
                {"shipmentId":"%s","shipmentNumber":"IN-00000001","sellerId":"%s","warehouseId":"%s",
                 "putAwayId":"%s","items":[%s],"recordedByUserId":"%s","recordedAt":"2026-12-01T10:00:00.000Z"}
                """.formatted(shipment, seller, warehouse, UUID.randomUUID(), String.join(",", items),
                UUID.randomUUID());
    }

    private UUID send(String data) {
        return send(UUID.randomUUID(), TYPE, data);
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
        return jdbc.sql("SELECT count(*) FROM processed_event WHERE event_id = ?").param(eventId)
                .query(Integer.class).single();
    }

    private long outboxRows() {
        return jdbc.sql("SELECT coalesce(max(seq), 0) FROM outbox_event").query(Long.class).single();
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

    private Map<String, Object> stockItem(UUID locationId, UUID productId) {
        return jdbc.sql("SELECT * FROM stock_item WHERE location_id = ? AND product_id = ?")
                .params(locationId, productId).query().singleRow();
    }

    /** The product_stock row, or null. */
    private Map<String, Object> total(UUID productId) {
        return jdbc.sql("SELECT * FROM product_stock WHERE product_id = ?").param(productId).query().listOfRows()
                .stream().findFirst().orElse(null);
    }

    private List<Map<String, Object>> units(UUID productId) {
        return jdbc.sql("SELECT * FROM inventory_unit WHERE product_id = ?").param(productId).query().listOfRows();
    }

    private List<Map<String, Object>> movements(UUID productId) {
        return jdbc.sql("SELECT * FROM stock_movement WHERE product_id = ?").param(productId).query().listOfRows();
    }
}
