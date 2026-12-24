package com.wfp.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import com.wfp.inventory.support.KafkaTestSupport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/** UC-INVENTORY-015 through Kafka. The event types are copied from events.md. */
@ExtendWith(OutputCaptureExtension.class)
class ReleaseListenerIntegrationTest extends ReservationTestBase {

    private static final String RELEASED = "inventory.InventoryReservationReleased.v1";

    @Autowired ReservationListener listener;

    /** UC-015 criterion 1: counters, records, ledger, one InventoryReservationReleased on the topic, audit. */
    @Test
    void aCancelledOrderGivesItsStockBack() {
        UUID product = product();
        UUID other = product();
        UUID warehouse = warehouse("WH-A", "DE");
        UUID first = stock(product, location(warehouse, "A-01"), 3);
        UUID second = stock(product, location(warehouse, "A-02"), 2);
        UUID otherItem = stock(other, location(warehouse, "A-03"), 9);
        UUID order = reserve(line(product, 5), line(other, 2));
        UUID reservation = (UUID) reservations(order).getFirst().get("id");

        var values = new ArrayList<String>();
        try (var topic = KafkaTestSupport.consumer(kafkaBootstrapServers(), "inventory.reservation.events")) {
            processed(send(CANCELLED, order, cancelData(order, "READY_FOR_PICKING")));
            await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
                topic.poll(Duration.ofMillis(200)).forEach(r -> {
                    if (order.toString().equals(r.key())) {
                        values.add(r.value());
                    }
                });
                assertThat(values).anyMatch(value -> value.contains(RELEASED));
            });
        }

        assertThat(item(first)).containsEntry("on_hand", 3).containsEntry("reserved", 0).containsEntry("available", 3);
        assertThat(item(second)).containsEntry("reserved", 0).containsEntry("available", 2);
        assertThat(item(otherItem)).containsEntry("reserved", 0).containsEntry("available", 9);
        assertThat(total(product)).containsEntry("on_hand", 5).containsEntry("reserved", 0)
                .containsEntry("available", 5);
        assertThat(total(other)).containsEntry("reserved", 0).containsEntry("available", 9);
        assertThat(reservations(order)).singleElement().satisfies(r -> {
            assertThat(r).containsEntry("status", "RELEASED").containsEntry("release_reason", "ORDER_CANCELLED")
                    .containsEntry("updated_by", null);
            assertThat(r.get("released_at")).isNotNull();
        });
        assertThat(jdbc.sql("""
                        SELECT stock_item_id, reserved_delta, on_hand_delta FROM stock_movement
                        WHERE movement_type = 'RELEASE' AND source_type = 'RESERVATION' AND source_id = ?""")
                .param(reservation).query().listOfRows())
                .extracting(row -> row.get("stock_item_id"), row -> row.get("reserved_delta"),
                        row -> row.get("on_hand_delta"))
                .containsExactlyInAnyOrder(tuple(first, -3, 0), tuple(second, -2, 0), tuple(otherItem, -2, 0));

        JsonNode event = results(order).getLast();
        assertThat(event.path("type").asString()).isEqualTo(RELEASED);
        assertThat(event.path("subject").asString()).isEqualTo(order.toString());
        assertThat(event.path("sellerid").asString()).isEqualTo(seller.toString());
        JsonNode data = event.path("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("reservationId", "fulfillmentOrderId", "sellerId",
                "warehouseId", "reason", "releasedAt");
        assertThat(data.path("reservationId").asString()).isEqualTo(reservation.toString());
        assertThat(data.path("fulfillmentOrderId").asString()).isEqualTo(order.toString());
        assertThat(data.path("warehouseId").asString()).isEqualTo(warehouse.toString());
        assertThat(data.path("reason").asString()).isEqualTo("ORDER_CANCELLED");
        assertThat(data.path("releasedAt").asString()).matches(".+\\.\\d{3}Z");

        JsonNode audit = published("audit.events", order).getLast().path("data");
        assertThat(audit.path("action").asString()).isEqualTo("RESERVATION_RELEASED");
        assertThat(audit.path("actorId").asString()).isEqualTo("system:inventory-service");
        assertThat(audit.path("resourceType").asString()).isEqualTo("FULFILLMENT_ORDER");
        assertThat(audit.path("resourceId").asString()).isEqualTo(order.toString());
        assertThat(audit.path("sellerId").asString()).isEqualTo(seller.toString());
        assertThat(audit.path("warehouseId").asString()).isEqualTo(warehouse.toString());
        assertThat(audit.path("details").path("fulfillmentOrderId").asString()).isEqualTo(order.toString());
        assertThat(audit.path("details").path("reason").asString()).isEqualTo("ORDER_CANCELLED");
    }

    /**
     * UC-015 criterion 2: exactly the units of the order return to AVAILABLE, with history. The payload is that of a
     * manager's cancellation, with warehouse and reason code.
     */
    @Test
    void theUnitsOfACancelledOrderAreAvailableAgain() {
        UUID product = product(UUID.randomUUID(), "SERIALIZED");
        UUID warehouse = warehouse("WH-A", "DE");
        stock(product, location(warehouse, "A-01"), 5);
        UUID order = reserve(line(product, 3));
        UUID kept = reserve(line(product, 1));
        UUID reservation = (UUID) reservations(order).getFirst().get("id");
        List<UUID> units = jdbc.sql("SELECT id FROM inventory_unit WHERE current_reservation_id = ? ORDER BY id")
                .param(reservation).query(UUID.class).list();

        processed(send(CANCELLED, order, """
                {"orderId":"%s","orderNumber":"FO-00000001","sellerId":"%s","orderType":"STANDARD","warehouseId":"%s",
                 "previousStatus":"PICKING","reasonCode":"ITEM_NOT_FOUND","cancelledByUserId":"%s",
                 "cancelledAt":"2026-12-24T12:00:00.000Z"}""".formatted(order, seller, warehouse, UUID.randomUUID())));

        assertThat(units).hasSize(3);
        assertThat(jdbc.sql("""
                        SELECT count(*) FROM inventory_unit WHERE id IN (:ids) AND status = 'AVAILABLE'
                            AND current_reservation_id IS NULL""")
                .param("ids", units).query(Integer.class).single()).isEqualTo(3);
        assertThat(jdbc.sql("""
                        SELECT unit_id FROM inventory_unit_history WHERE cause = 'RELEASED' AND cause_id = ?
                            AND from_status = 'RESERVED' AND to_status = 'AVAILABLE' ORDER BY unit_id""")
                .param(reservation).query(UUID.class).list()).isEqualTo(units);
        assertThat(total(product)).containsEntry("on_hand", 5).containsEntry("reserved", 1);
        assertThat(reservations(kept).getFirst()).containsEntry("status", "ACTIVE");
        assertConsistent(product);
    }

    /**
     * UC-015 criterion 3 and A1: no reservation (never seen, or on hold after a failure): only the inbox row and the
     * remembered cancellation.
     */
    @Test
    void aCancellationWithoutAReservationIsOnlyRemembered() {
        UUID product = product();
        UUID item = stock(product, location(warehouse("WH-A", "DE"), "A-01"), 1);
        UUID onHold = reserve(line(product, 2));
        UUID unknown = UUID.randomUUID();
        long outbox = outboxRows();

        processed(send(CANCELLED, onHold, cancelData(onHold, "ON_HOLD")));
        processed(send(CANCELLED, unknown, cancelData(unknown, "AWAITING_RESERVATION")));

        assertThat(outboxRows()).isEqualTo(outbox);
        assertThat(reservations(onHold)).isEmpty();
        assertThat(item(item)).containsEntry("reserved", 0);
        assertThat(total(product)).containsEntry("reserved", 0);
        assertThat(cancellations(onHold)).isEqualTo(1);
        assertThat(cancellations(unknown)).isEqualTo(1);
    }

    /** UC-014 A4 and UC-015 A1: cancel first, then the created or a replayed retry event, all repeated. */
    @Test
    void anOrderCancelledBeforeItsReservationIsNeverReserved() {
        UUID product = product(UUID.randomUUID(), "SERIALIZED");
        UUID item = stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
        UUID order = UUID.randomUUID();
        String data = orderData(order, "DE", line(product, 3));
        String cancellation = cancelData(order, "AWAITING_RESERVATION");
        UUID cancel = send(CANCELLED, order, cancellation);
        send(cancel, CANCELLED, order, cancellation);
        processed(send(CANCELLED, order, cancellation));

        UUID created = send(CREATED, order, data);
        send(created, CREATED, order, data);
        processed(send(CREATED, order, data));
        UUID retried = send(RETRIED, order, retryData(data, 2));
        processed(send(RETRIED, order, retryData(data, 2)));

        assertThat(inbox(created)).isEqualTo(1);
        assertThat(inbox(retried)).isEqualTo(1);
        assertThat(reservations(order)).isEmpty();
        assertThat(attempts(order)).isEmpty();
        assertThat(results(order)).isEmpty();
        assertThat(published("audit.events", order)).isEmpty();
        assertThat(item(item)).containsEntry("on_hand", 5).containsEntry("reserved", 0);
        assertThat(total(product)).containsEntry("reserved", 0).containsEntry("available", 5);
        assertThat(cancellations(order)).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM inventory_unit WHERE product_id = ? AND status = 'AVAILABLE'")
                .param(product).query(Integer.class).single()).isEqualTo(5);
        assertThat(reservations(reserve(line(product, 5)))).hasSize(1); // other orders are not affected
    }

    /** UC-014 A4: an order on hold, retried and cancelled: a replayed retry does not reserve the new stock. */
    @Test
    void anOnHoldOrderThatWasRetriedAndCancelledStaysUnreserved() {
        UUID product = product();
        UUID location = location(warehouse("WH-A", "DE"), "A-01");
        UUID order = UUID.randomUUID();
        String data = orderData(order, "DE", line(product, 2));
        processed(send(CREATED, order, data));
        processed(send(RETRIED, order, retryData(data, 2)));
        processed(send(CANCELLED, order, cancelData(order, "ON_HOLD")));
        stock(product, location, 5);

        processed(send(RETRIED, order, retryData(data, 2)));
        processed(send(RETRIED, order, retryData(data, 3)));

        assertThat(reservations(order)).isEmpty();
        assertThat(attempts(order)).extracting(a -> a.get("outcome")).containsExactly("FAILED", "FAILED");
        assertThat(results(order)).hasSize(2);
        assertThat(total(product)).containsEntry("reserved", 0).containsEntry("available", 5);
    }

    /** UC-014 A4: the replayed event of a cancelled order is acknowledged even if its product is still unknown (E1). */
    @Test
    void aCancelledOrderWithAnUnknownProductIsAcknowledged() {
        UUID order = UUID.randomUUID();
        processed(send(CANCELLED, order, cancelData(order, "AWAITING_RESERVATION")));

        processed(send(CREATED, order, orderData(order, "DE", line(UUID.randomUUID(), 1))));

        assertThat(results(order)).isEmpty();
    }

    /** UC-015 criterion 4, BR-2 and A3: redelivery and a second cancel event release only once. */
    @Test
    void aRepeatedCancellationReleasesOnlyOnce() {
        UUID product = product();
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 10);
        UUID order = reserve(line(product, 5));
        reserve(line(product, 2));
        UUID eventId = UUID.randomUUID();
        String data = cancelData(order, "READY_FOR_PICKING");
        send(eventId, CANCELLED, order, data);
        processed(send(eventId, CANCELLED, order, data));
        long outbox = outboxRows();
        processed(send(CANCELLED, order, data));

        assertThat(outboxRows()).isEqualTo(outbox);
        assertThat(total(product)).containsEntry("reserved", 2).containsEntry("available", 8);
        assertThat(results(order)).hasSize(2);
        assertThat(published("audit.events", order)).hasSize(2);
        assertConsistent(product);
    }

    /** UC-014 BR-6: a released order stays released when its created or a retry event is replayed. */
    @Test
    void aReleasedOrderIsNotReservedAgain() {
        UUID product = product();
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 10);
        UUID order = UUID.randomUUID();
        String data = orderData(order, "DE", line(product, 3));
        processed(send(CREATED, order, data));
        processed(send(CANCELLED, order, cancelData(order, "READY_FOR_PICKING")));

        processed(send(CREATED, order, data));
        processed(send(RETRIED, order, retryData(data, 2)));

        assertThat(total(product)).containsEntry("reserved", 0);
        assertThat(reservations(order)).singleElement()
                .satisfies(r -> assertThat(r).containsEntry("status", "RELEASED"));
        assertThat(attempts(order)).hasSize(1);
        assertThat(results(order)).hasSize(2);
    }

    /** UC-015 A2: the counters of a location that was deactivated meanwhile are restored too. */
    @Test
    void stockAtADeactivatedLocationIsReleased() {
        UUID product = product();
        UUID location = location(warehouse("WH-A", "DE"), "A-01");
        UUID item = stock(product, location, 5);
        UUID order = reserve(line(product, 5));
        jdbc.sql("UPDATE location_summary SET active = false WHERE location_id = ?").param(location).update();

        processed(send(CANCELLED, order, cancelData(order, "READY_FOR_PICKING")));

        assertThat(item(item)).containsEntry("reserved", 0).containsEntry("available", 5);
        assertThat(total(product)).containsEntry("reserved", 0);
    }

    /** UC-015 criterion 5 and E1: a consumed reservation is dead-lettered without retries and logged at ERROR. */
    @Test
    void aCancellationOfAConsumedReservationIsDeadLettered(CapturedOutput output) {
        UUID product = product();
        UUID item = stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
        UUID order = reserve(line(product, 2));
        jdbc.sql("UPDATE reservation SET status = 'CONSUMED', consumed_at = now() WHERE fulfillment_order_id = ?")
                .param(order).update();
        long outbox = outboxRows();

        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            dlt.poll(Duration.ofSeconds(2)); // joined before the clock starts
            long start = System.nanoTime();
            UUID eventId = send(CANCELLED, order, cancelData(order, "PICKING"));
            awaitDeadLettered(dlt, eventId);

            // the retries of a transient error take 3 seconds
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2_900));
            assertThat(inbox(eventId)).isZero();
        }

        assertThat(output.getAll().lines()
                .filter(l -> l.contains("Dead-lettering record") && l.contains(order.toString())))
                .singleElement().asString().contains("ERROR").contains("NonRetryableEventException");
        assertThat(item(item)).containsEntry("reserved", 2);
        assertThat(total(product)).containsEntry("reserved", 2);
        assertThat(outboxRows()).isEqualTo(outbox);
    }

    /** TL-9: a cancellation that can never be applied is dead-lettered and releases nothing. */
    @Test
    void unusableCancellationsAreDeadLettered() {
        UUID product = product();
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
        UUID order = reserve(line(product, 2));
        String valid = cancelData(order, "READY_FOR_PICKING");

        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            UUID[] bad = {
                    send(CANCELLED, order, valid.replace("\"orderId\"", "\"other\"")),
                    send(CANCELLED, order, valid.replace("\"sellerId\"", "\"other\"")),
                    send(CANCELLED, order, valid.replace(seller.toString(), UUID.randomUUID().toString())),
            };
            awaitDeadLettered(dlt, bad);
            for (UUID eventId : bad) {
                assertThat(inbox(eventId)).isZero();
            }
        }

        assertThat(total(product)).containsEntry("reserved", 2);
        assertThat(reservations(order).getFirst()).containsEntry("status", "ACTIVE");
    }

    /** UC-015: the release, its event, the audit entry and the inbox row are one transaction. */
    @Test
    void theWholeReleaseIsOneTransaction() {
        UUID product = product(UUID.randomUUID(), "SERIALIZED");
        UUID item = stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
        UUID order = reserve(line(product, 5));
        UUID eventId = UUID.randomUUID();
        String message = envelope(eventId, CANCELLED, order, cancelData(order, "READY_FOR_PICKING"));
        executeAsOwner("""
                CREATE OR REPLACE FUNCTION refuse_release_audit() RETURNS trigger AS $f$
                BEGIN
                    IF NEW.topic = 'audit.events' AND NEW.message_key = '%s' THEN
                        RAISE EXCEPTION 'injected';
                    END IF;
                    RETURN NEW;
                END $f$ LANGUAGE plpgsql;
                CREATE TRIGGER refuse_release_audit BEFORE INSERT ON outbox_event
                    FOR EACH ROW EXECUTE FUNCTION refuse_release_audit();
                """.formatted(order));
        try {
            assertThatThrownBy(() -> listener.onOrderEvent(message)).rootCause().hasMessageContaining("injected");
        } finally {
            executeAsOwner("DROP TRIGGER refuse_release_audit ON outbox_event; DROP FUNCTION refuse_release_audit();");
        }

        assertThat(reservations(order).getFirst()).containsEntry("status", "ACTIVE");
        assertThat(item(item)).containsEntry("reserved", 5);
        assertThat(total(product)).containsEntry("reserved", 5);
        assertThat(results(order)).hasSize(1);
        assertThat(inbox(eventId)).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM inventory_unit WHERE product_id = ? AND status = 'RESERVED'")
                .param(product).query(Integer.class).single()).isEqualTo(5);
    }

    private int cancellations(UUID order) {
        return jdbc.sql("SELECT count(*) FROM order_cancellation WHERE fulfillment_order_id = ? AND seller_id = ?")
                .params(order, seller).query(Integer.class).single();
    }

    private UUID reserve(Line... lines) {
        UUID order = UUID.randomUUID();
        processed(send(CREATED, order, orderData(order, "DE", lines)));
        return order;
    }

    /** Outbox rows of this test's seller: relayed rows of earlier tests do not count. */
    private long outboxRows() {
        return jdbc.sql("SELECT count(*) FROM outbox_event WHERE payload->>'sellerid' = ?")
                .param(seller.toString()).query(Long.class).single();
    }
}
