package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.wfp.fulfillment.support.KafkaTestSupport;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.kafka.core.KafkaTemplate;

/** UC-FULFILLMENT-005 and 006, through Kafka. */
@ExtendWith(OutputCaptureExtension.class)
class ReservationResultIntegrationTest extends ReservationTestBase {

    private static final String TOPIC = "inventory.reservation.events";

    @Autowired KafkaTemplate<Object, Object> kafka;

    /** UC-005 criteria 1 and 6: warehouse, reservation, allocations, units, event; the seller sees no warehouse. */
    @Test
    void reservedMakesTheOrderReadyForPickingWithItsPickList() throws Exception {
        UUID mugs = product();
        UUID phones = serializedProduct();
        Result created = create(order(List.of(line(mugs, 5), line(phones, 2))));
        UUID orderId = UUID.fromString(created.body().get("id").asString());
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        var allocations = List.of(allocation(mugs, 3, List.of()), allocation(mugs, 2, List.of()),
                allocation(phones, 2, List.of(unit(first, "IU0000000001"),
                        Map.of("unitId", second, "barcode", "IU0000000002", "manufacturerSerial", "SN-2"))));
        String data = reserved(orderId, sellerId, allocations);

        send(RESERVED, orderId, data, UUID.randomUUID());
        await().atMost(Duration.ofSeconds(30)).until(() -> status(orderId).equals("READY_FOR_PICKING"));

        var row = row(orderId);
        assertThat(row).containsEntry("warehouse_id", warehouseId)
                .containsEntry("reservation_id", UUID.fromString(json.readTree(data).get("reservationId").asString()))
                .containsEntry("ready_for_picking_at", Timestamp.from(Instant.parse(RESERVED_AT)))
                .containsEntry("version", 1L);
        assertThat(row.get("updated_by")).isNull();
        assertThat(jdbc.sql("""
                        SELECT a.quantity FROM pick_allocation a JOIN fulfillment_order_line l ON l.id = a.line_id
                        WHERE a.order_id = ? AND l.product_id = a.product_id AND a.seller_id = ?
                        ORDER BY l.line_no, a.quantity DESC
                        """).params(orderId, sellerId).query(Integer.class).list()).containsExactly(3, 2, 2);
        assertThat(jdbc.sql("""
                        SELECT unit_id || ' ' || barcode || ' ' || coalesce(manufacturer_serial, '-')
                        FROM pick_allocation_unit WHERE order_id = ? ORDER BY barcode
                        """).param(orderId).query(String.class).list())
                .containsExactly(first + " IU0000000001 -", second + " IU0000000002 SN-2");

        assertThat(published(orderId, READY)).singleElement().satisfies(event -> {
            assertThat(event.get("sellerid").asString()).isEqualTo(sellerId.toString());
            var payload = event.get("data");
            assertThat(payload.propertyNames()).containsExactlyInAnyOrder("orderId", "orderNumber", "sellerId",
                    "orderType", "warehouseId", "pickList", "readyAt");
            assertThat(payload.get("warehouseId").asString()).isEqualTo(warehouseId.toString());
            assertThat(payload.get("readyAt").asString()).isEqualTo(RESERVED_AT);
            assertThat(payload.get("pickList")).isEqualTo(json.readTree(data).get("allocations"));
        });
        // BR-5: inventory records the reservation
        assertThat(published(orderId, "audit.AuditRecorded.v1")).hasSize(1);

        var view = read(seller, "/" + orderId);
        assertThat(view.body().get("status").asString()).isEqualTo("READY_FOR_PICKING");
        assertThat(view.body().toString()).doesNotContain(warehouseId.toString(), "A-01-02", "IU0000000001",
                "warehouse", "location");
    }

    /** UC-005 criterion 2 and A2: a second delivery, and a second result, change nothing. */
    @Test
    void aDuplicateOrLateReservedEventIsAppliedOnce() throws Exception {
        Placed order = placed(2);
        UUID eventId = UUID.randomUUID();
        String data = reserved(order);

        send(RESERVED, order.id(), data, eventId);
        send(RESERVED, order.id(), data, eventId);
        UUID other = send(RESERVED, order.id(), reserved(order), UUID.randomUUID());
        // a failure that comes too late does not put a released order on hold either
        UUID late = send(FAILED, order.id(), failed(order), UUID.randomUUID());
        await().atMost(Duration.ofSeconds(30)).until(() -> processed(late) == 1);

        assertThat(processed(eventId)).isEqualTo(1);
        assertThat(processed(other)).isEqualTo(1);
        assertThat(status(order.id())).isEqualTo("READY_FOR_PICKING");
        assertThat(allocations(order.id())).isEqualTo(1);
        assertThat(published(order.id(), READY)).hasSize(1);
        assertThat(published(order.id(), PUT_ON_HOLD)).isEmpty();
        assertThat(version(order.id())).isEqualTo(1);
    }

    /** UC-006 criteria 1, 4 and 5: hold data with SKU, event, system audit, seller view. */
    @Test
    void failedPutsTheOrderOnHold() throws Exception {
        Placed order = placed(5);
        String sku = jdbc.sql("SELECT sku FROM fulfillment_order_line WHERE order_id = ?").param(order.id())
                .query(String.class).single();
        UUID eventId = UUID.randomUUID();
        String data = failed(order.id(), sellerId, "INSUFFICIENT_STOCK",
                List.of(shortage(order.productId(), 5, 6, "NOT_IN_SINGLE_WAREHOUSE")));

        send(FAILED, order.id(), data, eventId);
        send(FAILED, order.id(), data, eventId); // criterion 3
        UUID marker = send("inventory.InventoryReservationReleased.v1", order.id(), "{}", UUID.randomUUID());
        await().atMost(Duration.ofSeconds(30)).until(() -> processed(marker) == 1);

        var row = row(order.id());
        assertThat(row).containsEntry("status", "ON_HOLD").containsEntry("hold_reason", "INSUFFICIENT_STOCK")
                .containsEntry("held_at", Timestamp.from(Instant.parse(FAILED_AT))).containsEntry("version", 1L);
        assertThat(row.get("updated_by")).isNull();
        var expected = json.readTree("""
                [{"productId":"%s","sku":"%s","requested":5,"availableTotal":6,"reason":"NOT_IN_SINGLE_WAREHOUSE"}]
                """.formatted(order.productId(), sku));
        assertThat(json.readTree(row.get("hold_shortages").toString())).isEqualTo(expected);

        assertThat(published(order.id(), PUT_ON_HOLD)).singleElement().satisfies(event -> {
            var payload = event.get("data");
            assertThat(payload.propertyNames()).containsExactlyInAnyOrder("orderId", "orderNumber", "sellerId",
                    "orderType", "reason", "shortages", "heldAt");
            assertThat(payload.get("reason").asString()).isEqualTo("INSUFFICIENT_STOCK");
            assertThat(payload.get("shortages")).isEqualTo(expected);
            assertThat(payload.get("heldAt").asString()).isEqualTo(FAILED_AT);
        });
        assertThat(audited(order.id(), "FULFILLMENT_ORDER_PUT_ON_HOLD")).singleElement().satisfies(audit -> {
            assertThat(audit.get("actorId").asString()).isEqualTo("system:fulfillment-service");
            assertThat(audit.get("actorRoles").toString()).isEqualTo("[\"SYSTEM\"]");
            assertThat(audit.get("sellerId").asString()).isEqualTo(sellerId.toString());
            assertThat(audit.has("warehouseId")).isFalse();
            assertThat(audit.get("details").get("reason").asString()).isEqualTo("INSUFFICIENT_STOCK");
        });

        var view = read(seller, "/" + order.id()).body();
        assertThat(view.get("holdReason").asString()).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(view.get("holdShortages")).isEqualTo(expected);
        assertThat(view.get("heldAt").asString()).isEqualTo(FAILED_AT);
    }

    /** UC-005 criterion 3, UC-006 criterion 2 and the issue: a cancelled order stays cancelled. */
    @Test
    void resultsForACancelledOrderAreIgnored() throws Exception {
        Placed order = placed(2);
        cancel(order.id());

        UUID reservedId = send(RESERVED, order.id(), reserved(order), UUID.randomUUID());
        UUID failedId = send(FAILED, order.id(), failed(order), UUID.randomUUID());
        await().atMost(Duration.ofSeconds(30)).until(() -> processed(failedId) == 1);

        assertThat(processed(reservedId)).isEqualTo(1);
        assertThat(status(order.id())).isEqualTo("CANCELLED");
        assertThat(row(order.id()).get("warehouse_id")).isNull();
        assertThat(allocations(order.id())).isZero();
        assertThat(published(order.id(), READY)).isEmpty();
        assertThat(published(order.id(), PUT_ON_HOLD)).isEmpty();
    }

    /** A redelivered failure of the first attempt must not put the retried order on hold again. */
    @Test
    void theFailureOfAnEarlierAttemptRedeliveredAfterARetryIsSkipped() throws Exception {
        Placed order = placed(2);
        UUID firstFailure = UUID.randomUUID();
        String data = failed(order);
        send(FAILED, order.id(), data, firstFailure);
        await().atMost(Duration.ofSeconds(30)).until(() -> status(order.id()).equals("ON_HOLD"));
        assertThat(retry(seller, order.id(), 1).status()).isEqualTo(200);

        send(FAILED, order.id(), data, firstFailure);
        UUID marker = send("inventory.InventoryReservationReleased.v1", order.id(), "{}", UUID.randomUUID());
        await().atMost(Duration.ofSeconds(30)).until(() -> processed(marker) == 1);
        assertThat(status(order.id())).isEqualTo("AWAITING_RESERVATION");

        // the answer of the second attempt is applied
        send(RESERVED, order.id(), reserved(order), UUID.randomUUID());
        await().atMost(Duration.ofSeconds(30)).until(() -> status(order.id()).equals("READY_FOR_PICKING"));
        assertThat(published(order.id(), PUT_ON_HOLD)).hasSize(1);
    }

    /**
     * UC-005 E1, E2 and criteria 4, 5; UC-006 E1, E3 and criteria 6, 7; TL-9: what can never be applied goes to the
     * dead-letter topic on the first attempt, with an ERROR log, and changes nothing.
     */
    @Test
    void contractErrorsAreDeadLetteredWithoutRetries(CapturedOutput output) throws Exception {
        Placed quantity = placed(2);
        UUID phones = serializedProduct();
        UUID serialOrder = UUID.fromString(create(order(List.of(line(phones, 2)))).body().get("id").asString());
        UUID unit = UUID.randomUUID();

        UUID id = quantity.id();
        UUID product = quantity.productId();
        var bad = new ArrayList<String[]>();
        // allocation invariants (BR-3)
        bad.add(data(id, RESERVED, reserved(id, sellerId, List.of(allocation(product, 1, List.of())))));
        bad.add(data(id, RESERVED, reserved(id, sellerId, List.of(allocation(product, 3, List.of())))));
        bad.add(data(id, RESERVED, reserved(id, sellerId, List.of())));
        bad.add(data(id, RESERVED, reserved(id, sellerId,
                List.of(allocation(product, 2, List.of()), allocation(UUID.randomUUID(), 1, List.of())))));
        bad.add(data(id, RESERVED, reserved(id, sellerId,
                List.of(allocation(product, 2, List.of(unit(UUID.randomUUID(), "IU1")))))));
        var twice = allocation(product, 1, List.of());
        bad.add(data(id, RESERVED, reserved(id, sellerId, List.of(twice, twice))));
        bad.add(data(serialOrder, RESERVED, reserved(serialOrder, sellerId,
                List.of(allocation(phones, 2, List.of(unit(unit, "IU1")))))));
        bad.add(data(serialOrder, RESERVED, reserved(serialOrder, sellerId,
                List.of(allocation(phones, 2, List.of(unit(unit, "IU1"), unit(unit, "IU2")))))));
        bad.add(data(serialOrder, RESERVED, reserved(serialOrder, sellerId, List.of(
                allocation(phones, 1, List.of(unit(unit, "IU1"))),
                allocation(phones, 1, List.of(unit(UUID.randomUUID(), "IU1")))))));
        // a value that does not fit its column
        bad.add(data(id, RESERVED, reserved(quantity).replace("A-01-02", "A".repeat(65))));
        // impossible states
        bad.add(data(id, RESERVED, reserved(UUID.randomUUID(), sellerId,
                List.of(allocation(product, 2, List.of())))));
        bad.add(data(id, RESERVED, reserved(id, UUID.randomUUID(), List.of(allocation(product, 2, List.of())))));
        var shortage = List.of(shortage(product, 2, 0, "INSUFFICIENT_STOCK"));
        bad.add(data(id, FAILED, failed(UUID.randomUUID(), sellerId, "INSUFFICIENT_STOCK", shortage)));
        bad.add(data(id, FAILED, failed(id, UUID.randomUUID(), "INSUFFICIENT_STOCK", shortage)));
        bad.add(data(id, FAILED, failed(id, sellerId, "INSUFFICIENT_STOCK",
                List.of(shortage(UUID.randomUUID(), 2, 0, "INSUFFICIENT_STOCK")))));
        bad.add(data(id, FAILED, failed(id, sellerId, "INSUFFICIENT_STOCK", List.of())));
        // unknown enum values
        bad.add(data(id, FAILED, failed(id, sellerId, "WAREHOUSE_CLOSED", shortage)));
        bad.add(data(id, FAILED, failed(id, sellerId, "INSUFFICIENT_STOCK",
                List.of(shortage(product, 2, 0, "RECALLED")))));
        // a missing field
        bad.add(data(id, FAILED, failed(quantity).replace("\"failedAt\"", "\"other\"")));

        executeAsOwner("CREATE SEQUENCE deliveries");
        executeAsOwner("""
                CREATE FUNCTION count_delivery() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN PERFORM nextval('deliveries'); RETURN NEW; END $$""");
        executeAsOwner("CREATE TRIGGER count_delivery BEFORE INSERT ON processed_event FOR EACH ROW "
                + "WHEN (NEW.topic = 'inventory.reservation.events') EXECUTE FUNCTION count_delivery()");
        try (var deadLetters = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            List<UUID> ids = new ArrayList<>();
            for (String[] event : bad) {
                ids.add(send(event[1], UUID.fromString(event[0]), event[2], UUID.randomUUID()));
            }
            var values = new ArrayList<String>();
            await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
                deadLetters.poll(Duration.ofMillis(200)).forEach(r -> values.add(r.value()));
                for (UUID eventId : ids) {
                    assertThat(values).anyMatch(value -> value.contains(eventId.toString()));
                }
            });

            // one delivery each: a retry would insert into the inbox again
            assertThat(jdbc.sql("SELECT last_value FROM deliveries").query(Long.class).single())
                    .isEqualTo(bad.size());
            assertThat(ids).allSatisfy(eventId -> assertThat(processed(eventId)).isZero());
        } finally {
            executeAsOwner("DROP FUNCTION count_delivery() CASCADE");
            executeAsOwner("DROP SEQUENCE deliveries");
        }
        assertThat(output).contains("ERROR", "Dead-lettering record " + TOPIC);
        for (UUID order : List.of(id, serialOrder)) {
            assertThat(status(order)).isEqualTo("AWAITING_RESERVATION");
            assertThat(allocations(order)).isZero();
            assertThat(published(order, READY)).isEmpty();
            assertThat(published(order, PUT_ON_HOLD)).isEmpty();
        }
    }

    private static String[] data(UUID key, String type, String data) {
        return new String[] {key.toString(), type, data};
    }

    /** What the cancellation of #102 will leave behind. */
    private void cancel(UUID orderId) {
        jdbc.sql("""
                UPDATE fulfillment_order SET status = 'CANCELLED', cancelled_from_status = 'AWAITING_RESERVATION',
                    cancelled_at = now(), cancelled_by = ?, cancelled_by_role = 'SELLER', version = version + 1
                WHERE id = ?
                """).params(userId, orderId).update();
    }

    private UUID send(String type, UUID orderId, String data, UUID eventId) {
        kafka.send(TOPIC, orderId.toString(), envelope(eventId, type, orderId, data)).join();
        return eventId;
    }
}
