package com.wfp.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.wfp.inventory.support.KafkaTestSupport;
import com.wfp.inventory.support.TestTokens;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;

/**
 * UC-INVENTORY-016 and UC-INVENTORY-017 (standard orders) through Kafka. The event types and payload fields are those
 * of events.md; the pick payload is built as fulfillment-service builds it ({@code OrderEvents.picked}).
 */
@ExtendWith(OutputCaptureExtension.class)
class ConsumptionListenerIntegrationTest extends ReservationTestBase {

    private static final String PICKED = "fulfillment.FulfillmentOrderPicked.v1";
    private static final String PACKED = "fulfillment.FulfillmentOrderPacked.v1";
    private static final String SHIPPED = "fulfillment.FulfillmentOrderShipped.v1";

    @Autowired ReservationListener listener;
    @Autowired MockMvc mvc;

    /** UC-016 criteria 1 and 5, BR-1 to BR-3: counters, reservation, ledger, seller view; nothing published. */
    @Test
    void aPickTakesTheReservedGoodsOutOfStock() throws Exception {
        UUID product = product();
        UUID warehouse = warehouse("WH-A", "DE");
        UUID first = stock(product, location(warehouse, "A-01"), 3);
        UUID second = stock(product, location(warehouse, "A-02"), 4);
        UUID order = reserve(line(product, 5));
        UUID kept = reserve(line(product, 1));
        long published = outboxRows();
        String data = pickData(order);

        twice(PICKED, order, data);

        assertThat(total(product)).containsEntry("on_hand", 2).containsEntry("reserved", 1)
                .containsEntry("available", 1);
        assertThat(List.of(item(first), item(second))).extracting(i -> i.get("available"))
                .containsExactlyInAnyOrder(0, 1);
        assertThat((int) item(first).get("on_hand") + (int) item(second).get("on_hand")).isEqualTo(2);
        assertThat(reservations(order)).singleElement().satisfies(r -> {
            assertThat(r).containsEntry("status", "CONSUMED").containsEntry("updated_by", null);
            assertThat(r.get("consumed_at")).isNotNull();
        });
        assertThat(reservations(kept).getFirst()).containsEntry("status", "ACTIVE");
        assertThat(jdbc.sql("""
                        SELECT on_hand_delta, reserved_delta FROM stock_movement
                        WHERE movement_type = 'PICK' AND source_type = 'FULFILLMENT_ORDER' AND source_id = ?""")
                .param(order).query().listOfRows())
                .extracting(m -> m.get("on_hand_delta"), m -> m.get("reserved_delta"))
                .containsExactlyInAnyOrder(tuple(-4, -4), tuple(-1, -1));
        assertThat(outboxRows()).isEqualTo(published);
        assertConsistent(product);
        JsonNode summary = view("/api/v1/stock-summaries/" + product);
        assertThat(summary.path("onHand").asInt()).isEqualTo(2);
        assertThat(summary.path("reserved").asInt()).isEqualTo(1);
        assertThat(summary.path("available").asInt()).isEqualTo(1);
    }

    /**
     * UC-016 criteria 2 and 5 and UC-017 criteria 1 and 3: the units of one order through picking, packing and
     * shipping, with counters, history and the seller's view; every redelivery changes nothing.
     */
    @Test
    void theUnitsFollowTheOrderUntilItShips() throws Exception {
        UUID product = product(UUID.randomUUID(), "SERIALIZED");
        UUID item = stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
        UUID order = reserve(line(product, 3));
        List<UUID> units = unitsOf(order);

        twice(PICKED, order, pickData(order));

        assertThat(item(item)).containsEntry("on_hand", 2).containsEntry("reserved", 0);
        assertThat(total(product)).containsEntry("on_hand", 2).containsEntry("reserved", 0)
                .containsEntry("available", 2);
        assertUnits(units, "PICKED", order);

        twice(PACKED, order, packData(order, units));
        assertUnits(units, "PACKED", order);

        twice(SHIPPED, order, shipData(order, units));
        assertUnits(units, "SHIPPED", order);

        assertThat(total(product)).containsEntry("on_hand", 2).containsEntry("available", 2);
        assertThat(jdbc.sql("""
                        SELECT count(*) FROM inventory_unit WHERE product_id = ? AND status = 'AVAILABLE'""")
                .param(product).query(Integer.class).single()).isEqualTo(2);
        JsonNode unit = view("/api/v1/inventory-units/" + units.getFirst());
        assertThat(unit.path("status").asString()).isEqualTo("SHIPPED");
        assertThat(unit.path("history").valueStream().map(e -> e.path("cause").asString()))
                .containsExactly("RESERVED", "PICKED", "PACKED", "SHIPPED");
        assertThat(jdbc.sql("""
                        SELECT count(*) FROM inventory_unit_history WHERE unit_id IN (:ids)
                            AND cause IN ('PICKED', 'PACKED', 'SHIPPED') AND cause_id = :order
                            AND location_id IS NULL AND created_by IS NULL""")
                .param("ids", units).param("order", order).query(Integer.class).single()).isEqualTo(9);
    }

    /** UC-017 A1: an order of products tracked by quantity has no units to move. */
    @Test
    void packingAndShippingAnOrderWithoutUnitsChangesNothing() {
        UUID product = product();
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
        UUID order = reserve(line(product, 2));
        processed(send(PICKED, order, pickData(order)));
        long published = outboxRows();

        processed(send(PACKED, order, packData(order, List.of())));
        processed(send(SHIPPED, order, shipData(order, List.of())));

        assertThat(total(product)).containsEntry("on_hand", 3).containsEntry("reserved", 0);
        assertThat(outboxRows()).isEqualTo(published);
    }

    /** UC-016 criterion 3 and E1: a pick that differs from the allocations is dead-lettered and changes nothing. */
    @Test
    void aPickThatDiffersFromTheReservationIsDeadLettered(CapturedOutput output) {
        UUID product = product(UUID.randomUUID(), "SERIALIZED");
        UUID warehouse = warehouse("WH-A", "DE");
        UUID location = location(warehouse, "A-01");
        UUID item = stock(product, location, 5);
        UUID order = reserve(line(product, 2));
        List<UUID> units = unitsOf(order);
        String valid = pickData(order);
        UUID free = jdbc.sql("SELECT id FROM inventory_unit WHERE product_id = ? AND status = 'AVAILABLE' LIMIT 1")
                .param(product).query(UUID.class).single();

        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            UUID[] bad = {
                    send(PICKED, order, valid.replace("\"quantity\":2", "\"quantity\":1")),
                    send(PICKED, order, valid.replace(location.toString(), UUID.randomUUID().toString())),
                    send(PICKED, order, valid.replace(units.getFirst().toString(), free.toString())),
                    send(PICKED, order, valid.replace(units.getFirst().toString(), units.getLast().toString())),
                    send(PICKED, order, valid.replaceAll("\"picked\":\\[.*\\],\"pickedBy", "\"picked\":[],\"pickedBy")),
            };
            awaitDeadLettered(dlt, bad);
            for (UUID eventId : bad) {
                assertThat(inbox(eventId)).isZero();
            }
        }

        assertThat(output.getAll().lines()
                .filter(l -> l.contains("Dead-lettering record") && l.contains(order.toString())))
                .hasSize(5).allSatisfy(l -> assertThat(l).contains("ERROR").contains("NonRetryableEventException"));
        assertThat(item(item)).containsEntry("on_hand", 5).containsEntry("reserved", 2);
        assertThat(total(product)).containsEntry("on_hand", 5).containsEntry("reserved", 2);
        assertThat(reservations(order).getFirst()).containsEntry("status", "ACTIVE");
        assertUnits(units, "RESERVED", null);
    }

    /**
     * UC-016 E2 and TL-9: a pick without a reservation, after a release, a second time, of a return order or with
     * unusable data is dead-lettered without retries.
     */
    @Test
    void aPickThatFindsNoActiveReservationIsDeadLettered() {
        UUID product = product();
        UUID item = stock(product, location(warehouse("WH-A", "DE"), "A-01"), 10);
        UUID released = reserve(line(product, 2));
        String releasedPick = pickData(released);
        processed(send(CANCELLED, released, cancelData(released, "READY_FOR_PICKING")));
        UUID consumed = reserve(line(product, 3));
        String consumedPick = pickData(consumed);
        processed(send(PICKED, consumed, consumedPick));
        UUID active = reserve(line(product, 1));
        String activePick = pickData(active);
        UUID unknown = UUID.randomUUID();

        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            dlt.poll(Duration.ofSeconds(2)); // joined before the clock starts
            long start = System.nanoTime();
            UUID first = send(PICKED, unknown, activePick.replace(active.toString(), unknown.toString()));
            awaitDeadLettered(dlt, first);
            // the retries of a transient error take 3 seconds
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2_900));

            UUID[] bad = {
                    send(PICKED, released, releasedPick),
                    send(PICKED, consumed, consumedPick),
                    send(CANCELLED, consumed, cancelData(consumed, "PICKING")),
                    send(PICKED, active, activePick.replace(seller.toString(), UUID.randomUUID().toString())),
                    send(PICKED, active, activePick.replace("\"STANDARD\"", "\"RETURN_TO_SELLER\"")),
                    send(PICKED, active, activePick.replace("\"STANDARD\"", "\"OTHER\"")),
                    send(PICKED, active, activePick.replace("\"picked\"", "\"other\"")),
                    send(PICKED, active, activePick.replace("\"pickedAt\"", "\"other\"")),
                    send(SHIPPED, active, shipData(active, List.of()).replace("\"STANDARD\"", "\"RETURN_TO_SELLER\"")),
                    send(PACKED, active, packData(active, List.of()).replace("\"unitIds\"", "\"other\"")),
            };
            awaitDeadLettered(dlt, bad);
            for (UUID eventId : bad) {
                assertThat(inbox(eventId)).isZero();
            }
        }

        assertThat(item(item)).containsEntry("on_hand", 7).containsEntry("reserved", 1);
        assertThat(total(product)).containsEntry("on_hand", 7).containsEntry("reserved", 1);
        assertThat(reservations(active).getFirst()).containsEntry("status", "ACTIVE");
        assertConsistent(product);
    }

    /** UC-017 E1: a unit in the wrong status or of another order moves nothing, not even the other listed units. */
    @Test
    void aUnitInTheWrongStatusMovesNothing() {
        UUID product = product(UUID.randomUUID(), "SERIALIZED");
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
        UUID order = reserve(line(product, 2));
        UUID other = reserve(line(product, 1));
        List<UUID> units = unitsOf(order);
        List<UUID> foreign = unitsOf(other);
        String otherPick = pickData(other);

        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            // packed and shipped before picked
            awaitDeadLettered(dlt, send(PACKED, order, packData(order, units)),
                    send(SHIPPED, order, shipData(order, units)));
            assertUnits(units, "RESERVED", null);

            processed(send(PICKED, order, pickData(order)));
            processed(send(PICKED, other, otherPick));
            awaitDeadLettered(dlt,
                    send(SHIPPED, order, shipData(order, units)), // not packed yet
                    send(PACKED, order, packData(order, List.of(units.getFirst(), foreign.getFirst()))),
                    send(PACKED, order, packData(order, List.of(units.getFirst(), UUID.randomUUID()))),
                    send(PACKED, order, packData(order, List.of(units.getFirst(), units.getFirst()))));
        }

        assertUnits(units, "PICKED", order);
        assertUnits(foreign, "PICKED", other);
        assertThat(jdbc.sql("SELECT count(*) FROM inventory_unit_history WHERE cause IN ('PACKED', 'SHIPPED') "
                + "AND cause_id = ?").param(order).query(Integer.class).single()).isZero();
    }

    /** UC-016: counters, units, reservation and the inbox row are one transaction. */
    @Test
    void theWholePickIsOneTransaction() {
        UUID product = product(UUID.randomUUID(), "SERIALIZED");
        UUID item = stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
        UUID order = reserve(line(product, 5));
        UUID eventId = UUID.randomUUID();
        String message = envelope(eventId, PICKED, order, pickData(order));
        executeAsOwner("""
                CREATE OR REPLACE FUNCTION refuse_consume() RETURNS trigger AS $f$
                BEGIN
                    IF NEW.fulfillment_order_id = '%s' THEN
                        RAISE EXCEPTION 'injected';
                    END IF;
                    RETURN NEW;
                END $f$ LANGUAGE plpgsql;
                CREATE TRIGGER refuse_consume BEFORE UPDATE ON reservation
                    FOR EACH ROW EXECUTE FUNCTION refuse_consume();
                """.formatted(order));
        try {
            assertThatThrownBy(() -> listener.onOrderEvent(message)).rootCause().hasMessageContaining("injected");
        } finally {
            executeAsOwner("DROP TRIGGER refuse_consume ON reservation; DROP FUNCTION refuse_consume();");
        }

        assertThat(item(item)).containsEntry("on_hand", 5).containsEntry("reserved", 5);
        assertThat(total(product)).containsEntry("on_hand", 5).containsEntry("reserved", 5);
        assertThat(inbox(eventId)).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM inventory_unit WHERE product_id = ? AND status = 'RESERVED'")
                .param(product).query(Integer.class).single()).isEqualTo(5);
    }

    /**
     * UC-INVENTORY-003 criterion 3, BR-2 and BR-4: the staff counts of a serialized product equal its AVAILABLE and
     * RESERVED units at the location, before and after a pick, and picked units have no location.
     */
    @Test
    void theStaffViewCountsTheUnitsAtTheLocation() throws Exception {
        UUID product = product(UUID.randomUUID(), "SERIALIZED");
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
        UUID order = reserve(line(product, 3));
        List<UUID> units = unitsOf(order);

        assertStaffCounts(product, 5, 3);

        processed(send(PICKED, order, pickData(order)));

        assertStaffCounts(product, 2, 0);
        JsonNode picked = staffView("/api/v1/ops/inventory-units/" + units.getFirst());
        assertThat(picked.path("status").asString()).isEqualTo("PICKED");
        assertThat(picked.path("locationId").isMissingNode()).isTrue();
        assertThat(picked.path("locationCode").isMissingNode()).isTrue();
        assertThat(picked.path("reservationId").asString()).isNotEmpty();
        assertThat(picked.path("history").valueStream().map(e -> e.path("cause").asString()))
                .containsExactly("RESERVED", "PICKED");
        assertThat(picked.path("history").get(0).path("locationCode").asString()).isEqualTo("A-01");
        assertThat(picked.path("history").get(1).path("locationId").isMissingNode()).isTrue();
    }

    private void assertStaffCounts(UUID product, int onHand, int reserved) throws Exception {
        JsonNode item = staffView("/api/v1/stock-items?productId=" + product).path("content").get(0);
        assertThat(item.path("onHand").asInt()).isEqualTo(onHand);
        assertThat(item.path("reserved").asInt()).isEqualTo(reserved);
        assertThat(item.path("available").asInt()).isEqualTo(onHand - reserved);
        String units = "/api/v1/ops/inventory-units?productId=" + product + "&locationId="
                + item.path("locationId").asString();
        assertThat(staffView(units + "&status=AVAILABLE&status=RESERVED").path("page").path("totalElements").asInt())
                .isEqualTo(onHand);
        assertThat(staffView(units + "&status=RESERVED").path("page").path("totalElements").asInt())
                .isEqualTo(reserved);
    }

    private JsonNode staffView(String uri) throws Exception {
        return read(TestTokens.token(UUID.randomUUID().toString(), List.of("ADMIN"), null, null), uri);
    }

    private UUID reserve(Line... lines) {
        UUID order = UUID.randomUUID();
        processed(send(CREATED, order, orderData(order, "DE", lines)));
        return order;
    }

    /** Sends the event, then delivers it once more, and waits for a later event of the order to be through. */
    private void twice(String type, UUID order, String data) {
        UUID eventId = UUID.randomUUID();
        send(eventId, type, order, data);
        send(eventId, type, order, data);
        processed(send(CANCELLED + ".unknown", order, "{}"));
        assertThat(inbox(eventId)).isEqualTo(1);
    }

    /** The picked goods as fulfillment takes them over from {@code InventoryReserved.allocations[]}. */
    private String pickData(UUID order) {
        List<Map<String, Object>> picked = new ArrayList<>();
        for (JsonNode allocation : results(order).getFirst().path("data").path("allocations")) {
            picked.add(Map.of("productId", allocation.path("productId").asString(),
                    "locationId", allocation.path("locationId").asString(),
                    "quantity", allocation.path("quantity").asInt(),
                    "unitIds", allocation.path("units").valueStream().map(u -> u.path("unitId").asString())
                            .collect(Collectors.toList())));
        }
        return eventData(order, "\"picked\":" + json.writeValueAsString(picked) + ",\"pickedByUserId\":\""
                + UUID.randomUUID() + "\",\"pickedAt\":\"" + now() + "\"");
    }

    private String packData(UUID order, List<UUID> units) {
        return eventData(order, "\"unitIds\":" + json.writeValueAsString(units) + """
                ,"parcel":{"weightGrams":500,"lengthMm":100,"widthMm":100,"heightMm":100},"attachmentIds":[],
                "packedByUserId":"%s","packedAt":"%s\"""".formatted(UUID.randomUUID(), now()));
    }

    private String shipData(UUID order, List<UUID> units) {
        return eventData(order, "\"unitIds\":" + json.writeValueAsString(units) + """
                ,"carrier":"DHL","trackingNumber":"T-1","lines":[],"shippedByUserId":"%s","shippedAt":"%s\""""
                .formatted(UUID.randomUUID(), now()));
    }

    private String eventData(UUID order, String fields) {
        return """
                {"orderId":"%s","orderNumber":"FO-00000001","sellerId":"%s","orderType":"STANDARD",%s}"""
                .formatted(order, seller, fields);
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }

    private List<UUID> unitsOf(UUID order) {
        return jdbc.sql("""
                        SELECT u.id FROM inventory_unit u JOIN reservation r ON r.id = u.current_reservation_id
                        WHERE r.fulfillment_order_id = ? ORDER BY u.id""")
                .param(order).query(UUID.class).list();
    }

    private void assertUnits(List<UUID> units, String status, UUID outboundOrder) {
        assertThat(jdbc.sql("SELECT * FROM inventory_unit WHERE id IN (:ids)").param("ids", units).query()
                .listOfRows()).hasSize(units.size()).allSatisfy(unit -> {
                    assertThat(unit).containsEntry("status", status)
                            .containsEntry("outbound_order_id", outboundOrder);
                    assertThat(unit.get("location_id") == null).isEqualTo(outboundOrder != null);
                    assertThat(unit.get("current_reservation_id")).isNotNull();
                });
    }

    private JsonNode view(String uri) throws Exception {
        return read(TestTokens.token(UUID.randomUUID().toString(), List.of("SELLER"), seller.toString(), null), uri);
    }

    private JsonNode read(String token, String uri) throws Exception {
        var response = mvc.perform(get(uri).header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        return json.readTree(response.getContentAsString());
    }

    private long outboxRows() {
        return jdbc.sql("SELECT count(*) FROM outbox_event WHERE payload->>'sellerid' = ?")
                .param(seller.toString()).query(Long.class).single();
    }
}
