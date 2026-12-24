package com.wfp.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import com.wfp.inventory.support.KafkaTestSupport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;

/** UC-INVENTORY-014 and UC-INVENTORY-019, through Kafka. The event types are copied from events.md. */
class ReservationListenerIntegrationTest extends ReservationTestBase {

    private static final String TOPIC = "fulfillment.fulfillment-order.events";

    @Autowired KafkaTemplate<Object, Object> kafka;

    /** UC-014 criteria 1 and 11: counters, records, one InventoryReserved with location codes, audit. */
    @Test
    void anOrderForTheWholeStockIsReserved() {
        UUID product = product();
        UUID warehouse = warehouse("WH-A", "DE");
        UUID location = location(warehouse, "A-01");
        UUID item = stock(product, location, 5);
        UUID order = UUID.randomUUID();

        try (var topic = KafkaTestSupport.consumer(kafkaBootstrapServers(), "inventory.reservation.events")) {
            processed(send(CREATED, order, orderData(order, "DE", line(product, 5))));

            var values = new ArrayList<String>();
            await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
                topic.poll(Duration.ofMillis(200)).forEach(r -> {
                    if (order.toString().equals(r.key())) {
                        values.add(r.value());
                    }
                });
                assertThat(values).hasSize(1);
            });
        }

        assertThat(item(item)).containsEntry("reserved", 5).containsEntry("available", 0);
        assertThat(total(product)).containsEntry("reserved", 5).containsEntry("available", 0);
        assertThat(reservations(order)).singleElement().satisfies(r -> assertThat(r)
                .containsEntry("status", "ACTIVE").containsEntry("warehouse_id", warehouse)
                .containsEntry("seller_id", seller).containsEntry("recipient_country", "DE")
                .containsEntry("created_by", null));
        UUID reservation = (UUID) reservations(order).getFirst().get("id");
        assertThat(attempts(order)).singleElement().satisfies(a -> assertThat(a)
                .containsEntry("attempt_no", 1).containsEntry("outcome", "SUCCEEDED")
                .containsEntry("reservation_id", reservation));
        assertThat(jdbc.sql("""
                        SELECT movement_type, reserved_delta, on_hand_delta, source_type, source_id
                        FROM stock_movement WHERE stock_item_id = ?""").param(item).query().singleRow())
                .containsEntry("movement_type", "RESERVE").containsEntry("reserved_delta", 5)
                .containsEntry("on_hand_delta", 0).containsEntry("source_type", "RESERVATION")
                .containsEntry("source_id", reservation);

        JsonNode event = results(order).getFirst();
        assertThat(event.path("type").asString()).isEqualTo("inventory.InventoryReserved.v1");
        assertThat(event.path("subject").asString()).isEqualTo(order.toString());
        assertThat(event.path("sellerid").asString()).isEqualTo(seller.toString());
        JsonNode data = event.path("data");
        assertThat(data.path("reservationId").asString()).isEqualTo(reservation.toString());
        assertThat(data.path("warehouseId").asString()).isEqualTo(warehouse.toString());
        assertThat(data.path("reservedAt").asString()).matches(".+\\.\\d{3}Z");
        assertThat(data.path("allocations")).hasSize(1);
        JsonNode allocation = data.path("allocations").get(0);
        assertThat(allocation.path("productId").asString()).isEqualTo(product.toString());
        assertThat(allocation.path("sku").asString()).isEqualTo("SKU-1");
        assertThat(allocation.path("locationId").asString()).isEqualTo(location.toString());
        assertThat(allocation.path("locationCode").asString()).isEqualTo("A-01");
        assertThat(allocation.path("quantity").asInt()).isEqualTo(5);
        assertThat(allocation.path("units")).isEmpty();

        JsonNode audit = published("audit.events", order).getFirst().path("data");
        assertThat(audit.path("action").asString()).isEqualTo("INVENTORY_RESERVED");
        assertThat(audit.path("resourceType").asString()).isEqualTo("FULFILLMENT_ORDER");
        assertThat(audit.path("actorId").asString()).isEqualTo("system:inventory-service");
        assertThat(audit.path("actorRoles").get(0).asString()).isEqualTo("SYSTEM");
        assertThat(audit.path("warehouseId").asString()).isEqualTo(warehouse.toString());
        assertThat(audit.path("details").path("attemptNo").asInt()).isEqualTo(1);
        assertThat(audit.path("details").path("fulfillmentOrderId").asString()).isEqualTo(order.toString());
    }

    /** UC-014 criterion 2 and BR-4: country first, then stock, then code, over real stock. */
    @Test
    void theWarehouseIsChosenByCountryThenStockThenCode() {
        UUID product = product();
        UUID de = warehouse("WH-A", "DE");
        UUID fr = warehouse("WH-B", "FR");
        stock(product, location(de, "A-01"), 10);
        stock(product, location(fr, "B-01"), 20);

        assertThat(warehouseOf(reserve("FR", line(product, 1)))).isEqualTo(fr);
        assertThat(warehouseOf(reserve("DE", line(product, 1)))).isEqualTo(de);
        assertThat(warehouseOf(reserve("US", line(product, 1)))).isEqualTo(fr);

        UUID other = product();
        UUID second = warehouse("WH-2", "DE");
        UUID first = warehouse("WH-1", "DE");
        stock(other, location(second, "A-01"), 4);
        stock(other, location(first, "A-01"), 4);
        assertThat(warehouseOf(reserve("DE", line(other, 1)))).isEqualTo(first);
    }

    /** UC-014 criterion 3 and TL-32: enough in total, but no single warehouse. */
    @Test
    void anOrderNoSingleWarehouseCanShipFails() {
        UUID product = product();
        UUID a = stock(product, location(warehouse("WH-A", "DE"), "A-01"), 3);
        UUID b = stock(product, location(warehouse("WH-B", "FR"), "B-01"), 3);
        UUID order = reserve("DE", line(product, 5));

        assertFailed(order, "INSUFFICIENT_STOCK", tuple(product.toString(), 5, 6, "NOT_IN_SINGLE_WAREHOUSE"));
        assertThat(item(a)).containsEntry("reserved", 0);
        assertThat(item(b)).containsEntry("reserved", 0);
        assertThat(total(product)).containsEntry("reserved", 0);
    }

    /** UC-014 criterion 4; only the short product is listed. Receiving stock and inactive warehouses never count (BR-3). */
    @Test
    void anOrderForMoreThanThereIsFails() {
        UUID product = product();
        UUID plenty = product();
        UUID warehouse = warehouse("WH-A", "DE");
        stock(product, location(warehouse, "A-01"), 2);
        stock(product, location(warehouse, "R-01", "RECEIVING"), 50);
        stock(plenty, location(warehouse, "A-02"), 9);
        UUID closed = warehouse("WH-Z", "DE");
        stock(product, location(closed, "A-01"), 50);
        jdbc.sql("UPDATE warehouse_summary SET active = false WHERE warehouse_id = ?").param(closed).update();
        UUID order = reserve("DE", line(plenty, 1), line(product, 5));

        assertFailed(order, "INSUFFICIENT_STOCK", tuple(product.toString(), 5, 2, "INSUFFICIENT_STOCK"));
        assertThat(total(plenty)).containsEntry("reserved", 0);
    }

    /** UC-014 criterion 5 and A2: one location if it can, several otherwise. */
    @Test
    void usesAsFewLocationsAsPossible() {
        UUID product = product();
        UUID warehouse = warehouse("WH-A", "DE");
        UUID big = stock(product, location(warehouse, "A-01"), 8);
        UUID small = stock(product, location(warehouse, "A-02"), 5);

        reserve("DE", line(product, 5));
        assertThat(item(small)).containsEntry("reserved", 5);
        assertThat(item(big)).containsEntry("reserved", 0);

        UUID other = product();
        stock(other, location(warehouse, "B-01"), 2);
        stock(other, location(warehouse, "B-02"), 4);
        stock(other, location(warehouse, "B-03"), 3);
        UUID split = reserve("DE", line(other, 6));
        assertThat(results(split).getFirst().path("data").path("allocations"))
                .extracting(a -> a.path("locationCode").asString(), a -> a.path("quantity").asInt())
                .containsExactly(tuple("B-02", 4), tuple("B-03", 2));
        assertConsistent(other);
    }

    /** UC-014 criterion 6: exactly the allocated units become RESERVED and are in the event, lowest ID first. */
    @Test
    void aSerializedOrderReservesExactUnits() {
        UUID product = product(UUID.randomUUID(), "SERIALIZED");
        UUID location = location(warehouse("WH-A", "DE"), "A-01");
        stock(product, location, 4);
        UUID order = reserve("DE", line(product, 2));
        UUID reservation = (UUID) reservations(order).getFirst().get("id");

        List<UUID> expected = jdbc.sql("SELECT id FROM inventory_unit WHERE product_id = ? ORDER BY id LIMIT 2")
                .param(product).query(UUID.class).list();
        assertThat(jdbc.sql("""
                        SELECT id FROM inventory_unit WHERE product_id = ? AND status = 'RESERVED'
                            AND current_reservation_id = ? ORDER BY id""")
                .params(product, reservation).query(UUID.class).list()).isEqualTo(expected);
        JsonNode units = results(order).getFirst().path("data").path("allocations").get(0).path("units");
        assertThat(units).extracting(u -> UUID.fromString(u.path("unitId").asString()))
                .containsExactlyElementsOf(expected);
        assertThat(units.get(0).path("barcode").asString()).startsWith("IU");
        assertThat(units.get(0).path("manufacturerSerial").asString()).startsWith("SN-");
        assertThat(jdbc.sql("""
                        SELECT u.unit_id FROM reservation_allocation_unit u JOIN reservation_allocation a
                            ON a.id = u.allocation_id WHERE a.reservation_id = ? ORDER BY u.unit_id""")
                .param(reservation).query(UUID.class).list()).isEqualTo(expected);
        assertThat(jdbc.sql("""
                        SELECT unit_id FROM inventory_unit_history WHERE cause = 'RESERVED' AND cause_id = ?
                            AND from_status = 'AVAILABLE' AND to_status = 'RESERVED' ORDER BY unit_id""")
                .param(reservation).query(UUID.class).list()).isEqualTo(expected);
        assertThat(total(product)).containsEntry("on_hand", 4).containsEntry("reserved", 2);
        assertConsistent(product);
    }

    /** UC-014 criterion 8, BR-6: redelivery and a retry after success change nothing. */
    @Test
    void anOrderIsReservedOnlyOnce() {
        UUID product = product();
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 10);
        UUID order = UUID.randomUUID();
        String data = orderData(order, "DE", line(product, 3));
        UUID eventId = UUID.randomUUID();
        send(eventId, CREATED, order, data);
        send(eventId, CREATED, order, data);
        send(CREATED, order, data);
        processed(send(RETRIED, order, retryData(data, 2)));

        assertThat(total(product)).containsEntry("reserved", 3);
        assertThat(reservations(order)).hasSize(1);
        assertThat(attempts(order)).hasSize(1);
        assertThat(results(order)).hasSize(1);
        assertThat(published("audit.events", order)).hasSize(1);
    }

    /** UC-014 A1 and BR-6: a retry after a failure is a new attempt, and may succeed. */
    @Test
    void aRetryAfterAFailureIsANewAttempt() {
        UUID product = product();
        UUID location = location(warehouse("WH-A", "DE"), "A-01");
        UUID item = stock(product, location, 1);
        UUID order = UUID.randomUUID();
        String data = orderData(order, "DE", line(product, 2));
        processed(send(CREATED, order, data));
        processed(send(RETRIED, order, retryData(data, 2)));
        jdbc.sql("UPDATE stock_item SET on_hand = 2 WHERE id = ?").param(item).update();
        jdbc.sql("UPDATE product_stock SET on_hand = 2 WHERE product_id = ?").param(product).update();
        processed(send(RETRIED, order, retryData(data, 3)));

        assertThat(attempts(order)).extracting(a -> a.get("attempt_no"), a -> a.get("outcome"),
                        a -> a.get("failure_reason"))
                .containsExactly(tuple(1, "FAILED", "INSUFFICIENT_STOCK"), tuple(2, "FAILED", "INSUFFICIENT_STOCK"),
                        tuple(3, "SUCCEEDED", null));
        assertThat(results(order)).extracting(e -> e.path("type").asString()).containsExactly(
                "inventory.InventoryReservationFailed.v1", "inventory.InventoryReservationFailed.v1",
                "inventory.InventoryReserved.v1");
        assertThat(published("audit.events", order).get(2).path("data").path("details").path("attemptNo").asInt())
                .isEqualTo(3);
    }

    /** UC-014 criterion 9 and UC-019 criterion 2: after ProductDeactivated new reservations fail. */
    @Test
    void anInactiveProductFailsTheOrder() {
        UUID inactive = product();
        UUID active = product();
        UUID warehouse = warehouse("WH-A", "DE");
        stock(inactive, location(warehouse, "A-01"), 5);
        stock(active, location(warehouse, "A-02"), 5);
        UUID deactivation = UUID.randomUUID();
        kafka.send("catalog.product.events", inactive.toString(), envelope(deactivation,
                "catalog.ProductDeactivated.v1", inactive, """
                        {"productId":"%s","sellerId":"%s","sku":"SKU-1","name":"Mug","trackingMode":"QUANTITY",
                         "active":false,"trackingModeLocked":true,"version":2}""".formatted(inactive, seller))).join();
        processed(deactivation);

        UUID order = reserve("DE", line(active, 9), line(inactive, 1));

        assertFailed(order, "PRODUCT_INACTIVE", tuple(active.toString(), 9, 5, "INSUFFICIENT_STOCK"),
                tuple(inactive.toString(), 1, 5, "PRODUCT_INACTIVE"));
        assertThat(total(inactive)).containsEntry("reserved", 0);
    }

    /** UC-019 criterion 1: a deactivated location is not reserved from; what was reserved stays ACTIVE. */
    @Test
    void stockAtADeactivatedLocationIsNotReserved() {
        UUID product = product();
        UUID warehouse = warehouse("WH-A", "DE");
        UUID location = location(warehouse, "A-01");
        UUID item = stock(product, location, 5);
        UUID earlier = reserve("DE", line(product, 2));
        UUID deactivation = UUID.randomUUID();
        kafka.send("warehouse.location.events", location.toString(), envelope(deactivation,
                "warehouse.LocationDeactivated.v1", location, """
                        {"locationId":"%s","warehouseId":"%s","code":"A-01","type":"STORAGE","active":false,
                         "version":2}""".formatted(location, warehouse))).join();
        processed(deactivation);

        UUID order = reserve("DE", line(product, 1));

        assertFailed(order, "INSUFFICIENT_STOCK", tuple(product.toString(), 1, 0, "INSUFFICIENT_STOCK"));
        assertThat(item(item)).containsEntry("reserved", 2);
        assertThat(reservations(earlier)).singleElement()
                .satisfies(r -> assertThat(r).containsEntry("status", "ACTIVE"));
    }

    /** UC-014 criterion 10 and BR-8: a return order is not reserved and nothing is published. */
    @Test
    void aReturnOrderIsIgnored() {
        UUID product = product();
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
        UUID order = UUID.randomUUID();

        processed(send(CREATED, order, """
                {"orderId":"%s","orderNumber":"RS-00000001","sellerId":"%s","orderType":"RETURN_TO_SELLER",
                 "quarantineLotId":"%s","lines":[],"createdAt":"2026-12-24T10:00:00.000Z"}"""
                .formatted(order, seller, UUID.randomUUID())));

        assertThat(reservations(order)).isEmpty();
        assertThat(attempts(order)).isEmpty();
        assertThat(results(order)).isEmpty();
        assertThat(published("audit.events", order)).isEmpty();
        assertThat(total(product)).containsEntry("reserved", 0);
    }

    /** UC-014 criterion 11 and BR-1: if the audit entry cannot be written, nothing of the attempt stays. */
    @Test
    void theWholeAttemptIsOneTransaction() {
        UUID product = product();
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
        UUID order = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        String message = envelope(eventId, CREATED, order, orderData(order, "DE", line(product, 5)));
        executeAsOwner("""
                CREATE OR REPLACE FUNCTION refuse_audit() RETURNS trigger AS $f$
                BEGIN
                    IF NEW.topic = 'audit.events' AND NEW.message_key = '%s' THEN
                        RAISE EXCEPTION 'injected';
                    END IF;
                    RETURN NEW;
                END $f$ LANGUAGE plpgsql;
                CREATE TRIGGER refuse_audit BEFORE INSERT ON outbox_event FOR EACH ROW EXECUTE FUNCTION refuse_audit();
                """.formatted(order));
        try {
            assertThatThrownBy(() -> listener.onOrderEvent(message)).rootCause().hasMessageContaining("injected");
        } finally {
            executeAsOwner("DROP TRIGGER refuse_audit ON outbox_event; DROP FUNCTION refuse_audit();");
        }

        assertThat(reservations(order)).isEmpty();
        assertThat(attempts(order)).isEmpty();
        assertThat(results(order)).isEmpty();
        assertThat(total(product)).containsEntry("reserved", 0);
        assertThat(inbox(eventId)).isZero();
    }

    /** UC-014 E1, E4 and TL-9: an unknown product is retried; what can never be applied is dead-lettered. */
    @Test
    void unusableEventsAreDeadLettered() {
        UUID product = product();
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
        UUID order = UUID.randomUUID();
        String valid = orderData(order, "DE", line(product, 1));

        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            long start = System.nanoTime();
            UUID unknown = send(CREATED, order, orderData(order, "DE", line(UUID.randomUUID(), 1)));
            awaitDeadLettered(dlt, unknown);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThan(Duration.ofMillis(2_900));

            UUID[] bad = {
                    send(CREATED, order, valid.replace("\"STANDARD\"", "\"GIFT\"")),
                    send(CREATED, order, valid.replace("\"recipientCountry\"", "\"other\"")),
                    send(CREATED, order, valid.replace("\"quantity\":1", "\"quantity\":0")),
                    send(CREATED, order, orderData(order, "DE", line(product, 1), line(product, 1))),
                    send(CREATED, order, valid.replace(seller.toString(), UUID.randomUUID().toString())),
                    // a retry must name its attempt
                    send(RETRIED, order, valid),
            };
            awaitDeadLettered(dlt, bad);
            for (UUID eventId : bad) {
                assertThat(inbox(eventId)).isZero();
            }
            assertThat(inbox(unknown)).isZero();
        }
        assertThat(total(product)).containsEntry("reserved", 0);
        assertThat(attempts(order)).isEmpty();
    }

    @Autowired ReservationListener listener;

    private UUID reserve(String country, Line... lines) {
        UUID order = UUID.randomUUID();
        processed(send(CREATED, order, orderData(order, country, lines)));
        return order;
    }

    private Object warehouseOf(UUID orderId) {
        return reservations(orderId).getFirst().get("warehouse_id");
    }

    @SafeVarargs
    private void assertFailed(UUID order, String reason, org.assertj.core.groups.Tuple... shortages) {
        assertThat(reservations(order)).isEmpty();
        assertThat(attempts(order)).singleElement().satisfies(a -> assertThat(a)
                .containsEntry("outcome", "FAILED").containsEntry("failure_reason", reason));
        JsonNode stored = json.readTree(attempts(order).getFirst().get("shortages").toString());
        assertThat(results(order)).hasSize(1);
        JsonNode event = results(order).getFirst();
        assertThat(event.path("type").asString()).isEqualTo("inventory.InventoryReservationFailed.v1");
        JsonNode data = event.path("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("fulfillmentOrderId", "sellerId", "reason",
                "shortages", "failedAt");
        assertThat(data.path("reason").asString()).isEqualTo(reason);
        for (JsonNode list : List.of(data.path("shortages"), stored)) {
            assertThat(list).extracting(s -> s.path("productId").asString(), s -> s.path("requested").asInt(),
                            s -> s.path("availableTotal").asInt(), s -> s.path("reason").asString())
                    .containsExactly(shortages);
        }
        JsonNode audit = published("audit.events", order).getFirst().path("data");
        assertThat(audit.path("action").asString()).isEqualTo("RESERVATION_FAILED");
        assertThat(audit.path("resourceType").asString()).isEqualTo("FULFILLMENT_ORDER");
        assertThat(audit.path("resourceId").asString()).isEqualTo(order.toString());
        assertThat(audit.has("warehouseId")).isFalse();
        assertThat(audit.path("details").path("reason").asString()).isEqualTo(reason);
    }

    private UUID send(String type, UUID orderId, String data) {
        return send(UUID.randomUUID(), type, orderId, data);
    }

    private UUID send(UUID eventId, String type, UUID orderId, String data) {
        kafka.send(TOPIC, orderId.toString(), envelope(eventId, type, orderId, data)).join();
        return eventId;
    }

    private void processed(UUID eventId) {
        await().atMost(Duration.ofSeconds(30)).until(() -> inbox(eventId) == 1);
    }

    private int inbox(UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM processed_event WHERE event_id = ?").param(eventId)
                .query(Integer.class).single();
    }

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
