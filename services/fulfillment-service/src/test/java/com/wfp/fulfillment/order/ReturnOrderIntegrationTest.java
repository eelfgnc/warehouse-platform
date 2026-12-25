package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.wfp.fulfillment.common.inbox.NonRetryableEventException;
import com.wfp.fulfillment.support.KafkaTestSupport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;

/** UC-FULFILLMENT-007: return-to-seller orders from quarantine decisions. */
@ExtendWith(OutputCaptureExtension.class)
class ReturnOrderIntegrationTest extends ShipTestBase {

    private static final String TOPIC = "inventory.quarantine-lot.events";
    /** As in events.md. */
    private static final String DECIDED = "inventory.QuarantineDispositionDecided.v1";
    private static final String CREATED = "fulfillment.FulfillmentOrderCreated.v1";
    private static final String AUDIT = "RETURN_TO_SELLER_ORDER_CREATED";

    @Autowired QuarantineLotListener returns;
    @Autowired TaskListener tasks;
    @Autowired KafkaTemplate<Object, Object> kafka;

    private final UUID locationId = UUID.randomUUID();

    /** A decision to return a lot of {@code quantity} pieces; tests change the map. */
    private Map<String, Object> decision(UUID productId, String trackingMode, int quantity) {
        List<Map<String, Object>> units = new ArrayList<>();
        if (trackingMode.equals("SERIALIZED")) {
            for (int i = 0; i < quantity; i++) {
                units.add(new LinkedHashMap<>(Map.of("unitId", UUID.randomUUID(), "barcode", "IU-RET-" + i,
                        "manufacturerSerial", "SN-" + i, "reasonCode", "DAMAGED")));
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("lotId", UUID.randomUUID());
        data.put("lotNumber", "QL-00000042");
        data.put("sellerId", sellerId);
        data.put("warehouseId", warehouseId);
        data.put("locationId", locationId);
        data.put("locationCode", "Q-01-01");
        data.put("productId", productId);
        data.put("sku", "SKU-LOT");
        data.put("trackingMode", trackingMode);
        data.put("quantity", quantity);
        data.put("units", units);
        data.put("sourceType", "INSPECTION");
        data.put("decision", "RETURN_TO_SELLER");
        data.put("returnRecipient", order(List.of()).get("recipient"));
        data.put("decidedByUserId", userId);
        data.put("decidedAt", "2026-12-24T12:00:00.000Z");
        return data;
    }

    private String decided(UUID eventId, Map<String, Object> data) {
        return """
                {"specversion":"1.0","id":"%s","source":"/inventory-service","type":"%s","subject":"%s",
                 "time":"2026-12-24T12:00:00.000Z","datacontenttype":"application/json","sellerid":"%s","data":%s}
                """.formatted(eventId, DECIDED, data.get("lotId"), sellerId, json.writeValueAsString(data));
    }

    private void apply(Map<String, Object> data) {
        returns.onQuarantineLotEvent(decided(UUID.randomUUID(), data));
    }

    private List<UUID> ordersOfLot(Object lotId) {
        return jdbc.sql("SELECT id FROM fulfillment_order WHERE quarantine_lot_id = ?").param(lotId)
                .query(UUID.class).list();
    }

    private UUID returned(Map<String, Object> data) {
        apply(data);
        assertThat(ordersOfLot(data.get("lotId"))).hasSize(1);
        return ordersOfLot(data.get("lotId")).getFirst();
    }

    private Result staffGet(String authorization, String path) throws Exception {
        var response = mvc.perform(get(java.net.URI.create(OPS + path)).header("Authorization", authorization))
                .andReturn().getResponse();
        return new Result(response.getStatus(), json.readTree(response.getContentAsString()), null);
    }

    private static List<UUID> ids(Result page) {
        List<UUID> ids = new ArrayList<>();
        page.body().get("content").forEach(o -> ids.add(UUID.fromString(o.get("id").asString())));
        return ids;
    }

    /** Criteria 1 and 2: the order, its pick list and recipient, and the events and audit entry. */
    @Test
    void createsAnOrderThatIsReadyForPicking() throws Exception {
        UUID product = serializedProduct();
        Map<String, Object> data = decision(product, "SERIALIZED", 2);
        UUID id = returned(data);

        assertThat(row(id)).containsEntry("order_type", "RETURN_TO_SELLER").containsEntry("status", "READY_FOR_PICKING")
                .containsEntry("seller_id", sellerId).containsEntry("warehouse_id", warehouseId)
                .containsEntry("version", 0L);
        assertThat((String) row(id).get("order_number")).matches("^RS-[0-9]{8}$");
        assertThat(row(id).get("ready_for_picking_at")).isNotNull();
        assertThat(row(id).get("created_by")).isNull();
        assertThat(row(id).get("updated_by")).isNull();
        assertThat(row(id).get("reservation_id")).isNull();

        JsonNode staff = staffGet(worker, "/" + id).body();
        assertThat(staff.get("quarantineLotId").asString()).isEqualTo(data.get("lotId").toString());
        assertThat(staff.get("lines")).hasSize(1);
        assertThat(staff.get("lines").get(0).get("sku").asString()).isEqualTo("SKU-LOT");
        assertThat(staff.get("lines").get(0).get("productName").asString()).isEqualTo("Mug");
        assertThat(staff.get("lines").get(0).get("quantity").asInt()).isEqualTo(2);
        assertThat(staff.get("recipient").get("name").asString()).isEqualTo(NAME);
        assertThat(staff.get("recipient").get("address").get("line2").asString()).isEqualTo(LINE2);
        JsonNode pickList = staff.get("pickList");
        assertThat(pickList).hasSize(1);
        assertThat(pickList.get(0).get("locationId").asString()).isEqualTo(locationId.toString());
        assertThat(pickList.get(0).get("locationCode").asString()).isEqualTo("Q-01-01");
        assertThat(pickList.get(0).get("units").valueStream().map(u -> u.get("barcode").asString()))
                .containsExactly("IU-RET-0", "IU-RET-1");

        List<JsonNode> created = published(id, CREATED);
        assertThat(created).hasSize(1);
        JsonNode createdData = created.getFirst().get("data");
        assertThat(createdData.get("orderType").asString()).isEqualTo("RETURN_TO_SELLER");
        assertThat(createdData.get("quarantineLotId").asString()).isEqualTo(data.get("lotId").toString());
        assertThat(createdData.get("warehouseId").asString()).isEqualTo(warehouseId.toString());
        assertThat(createdData.get("recipientCountry").asString()).isEqualTo("US");
        assertThat(createdData.has("externalOrderReference")).isFalse();
        assertThat(createdData.has("salesChannel")).isFalse();
        assertThat(createdData.get("lines").get(0).get("lineId").asString()).isNotBlank();
        List<JsonNode> ready = published(id, READY);
        assertThat(ready).hasSize(1);
        JsonNode pick = ready.getFirst().get("data").get("pickList").get(0);
        assertThat(pick.get("productId").asString()).isEqualTo(product.toString());
        assertThat(pick.get("quantity").asInt()).isEqualTo(2);
        assertThat(pick.get("units")).hasSize(2);
        assertThat(created.getFirst().get("sellerid").asString()).isEqualTo(sellerId.toString());

        assertThat(audited(id, "FULFILLMENT_ORDER_CREATED")).isEmpty();
        List<JsonNode> audit = audited(id, AUDIT);
        assertThat(audit).hasSize(1);
        JsonNode entry = audit.getFirst();
        assertThat(entry.get("actorId").asString()).isEqualTo("system:fulfillment-service");
        assertThat(entry.get("actorRoles").valueStream().map(JsonNode::asString)).containsExactly("SYSTEM");
        assertThat(entry.get("sellerId").asString()).isEqualTo(sellerId.toString());
        assertThat(entry.get("warehouseId").asString()).isEqualTo(warehouseId.toString());
        assertThat(entry.get("details").get("lotNumber").asString()).isEqualTo("QL-00000042");
        assertThat(entry.get("details").get("quarantineLotId").asString()).isEqualTo(data.get("lotId").toString());
        assertThat(entry.get("details").get("decidedByUserId").asString()).isEqualTo(userId.toString());
        assertThat(entry.get("details").get("orderNumber").asString()).startsWith("RS-");
        assertThat(created.getFirst().toString() + ready.getFirst() + entry).doesNotContain(PERSONAL);
    }

    /** Criterion 8 (TL-20, BR-7). */
    @Test
    void aDeactivatedProductStillGetsItsReturnOrder() {
        UUID product = product(sellerId, "SKU-" + UUID.randomUUID(), false);

        UUID id = returned(decision(product, "QUANTITY", 3));

        assertThat(status(id)).isEqualTo("READY_FOR_PICKING");
        assertThat(published(id, READY).getFirst().get("data").get("pickList").get(0).get("units")).isEmpty();
    }

    /** Criterion 3 (A1): nothing is made of a disposal, but the event is recorded as handled. */
    @Test
    void aDisposalCreatesNothing() {
        Map<String, Object> data = decision(product(), "QUANTITY", 1);
        data.put("decision", "DISPOSE");
        data.remove("returnRecipient");
        UUID eventId = UUID.randomUUID();

        returns.onQuarantineLotEvent(decided(eventId, data));

        assertThat(ordersOfLot(data.get("lotId"))).isEmpty();
        assertThat(processed(eventId)).isOne();
        assertThat(eventsOf(sellerId)).isZero();
    }

    /** Criterion 4 (A2, BR-5): the same event again, and the same lot under another event ID. */
    @Test
    void aLotGetsOneReturnOrder() {
        Map<String, Object> data = decision(product(), "QUANTITY", 2);
        String event = decided(UUID.randomUUID(), data);
        UUID other = UUID.randomUUID();

        returns.onQuarantineLotEvent(event);
        returns.onQuarantineLotEvent(event);
        returns.onQuarantineLotEvent(decided(other, data));

        List<UUID> orders = ordersOfLot(data.get("lotId"));
        assertThat(orders).hasSize(1);
        assertThat(processed(other)).isOne();
        assertThat(published(orders.getFirst(), CREATED)).hasSize(1);
        assertThat(published(orders.getFirst(), READY)).hasSize(1);
        assertThat(audited(orders.getFirst(), AUDIT)).hasSize(1);
    }

    /** Criterion 7: one sequence for both kinds. */
    @Test
    void standardAndReturnNumbersNeverCollide() throws Exception {
        Placed standard = placed(1);
        UUID returnOrder = returned(decision(standard.productId(), "QUANTITY", 1));
        Placed next = placed(1);

        List<Long> numbers = new ArrayList<>();
        for (UUID id : List.of(standard.id(), returnOrder, next.id())) {
            numbers.add(Long.parseLong(((String) row(id).get("order_number")).substring(3)));
        }
        assertThat(numbers).isSorted().doesNotHaveDuplicates();
    }

    /** Errors E2 and E3: what can never become an order. The message names no personal data. */
    @Test
    @SuppressWarnings("unchecked")
    void rejectsAnUnusableDecisionWithoutRetry() {
        UUID product = serializedProduct();
        List<Consumer<Map<String, Object>>> faults = new ArrayList<>();
        faults.add(data -> data.remove("returnRecipient"));
        for (String field : List.of("name", "phone", "email", "address")) {
            faults.add(data -> ((Map<String, Object>) data.get("returnRecipient")).remove(field));
        }
        for (String field : List.of("line1", "city", "country")) {
            faults.add(data -> ((Map<String, Object>) ((Map<String, Object>) data.get("returnRecipient"))
                    .get("address")).put(field, " "));
        }
        faults.add(data -> ((Map<String, Object>) data.get("returnRecipient")).put("phone", "0555 010"));
        faults.add(data -> ((List<?>) data.get("units")).removeLast());
        faults.add(data -> data.put("trackingMode", "QUANTITY"));
        faults.add(data -> {
            List<Object> units = (List<Object>) data.get("units");
            units.set(1, units.get(0));
        });
        faults.add(data -> data.put("quantity", 0));
        faults.add(data -> {
            data.put("trackingMode", "QUANTITY");
            data.put("units", List.of());
            data.put("quantity", 100_001);
        });
        faults.add(data -> data.put("decision", "DONATE"));
        faults.add(data -> data.remove("decision"));
        for (String field : List.of("lotId", "lotNumber", "sellerId", "warehouseId", "locationId", "locationCode",
                "productId", "sku", "trackingMode", "quantity", "decidedByUserId")) {
            faults.add(data -> data.remove(field));
        }

        for (Consumer<Map<String, Object>> fault : faults) {
            Map<String, Object> data = decision(product, "SERIALIZED", 2);
            data.put("returnRecipient", new LinkedHashMap<>((Map<String, Object>) data.get("returnRecipient")));
            Object lotId = data.get("lotId");
            fault.accept(data);

            assertThatThrownBy(() -> apply(data)).as("%s", data.keySet())
                    .isInstanceOf(NonRetryableEventException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain(PERSONAL));
            assertThat(ordersOfLot(lotId)).isEmpty();
        }
        assertThat(ordersOf(sellerId)).isZero();
    }

    /** Criteria 5 and 6, through Kafka: the dead-letter topic, no partial order, no personal data in the log. */
    @Test
    @SuppressWarnings("unchecked")
    void deadLettersAMissingProductAfterRetriesAndAMissingPhoneAtOnce(CapturedOutput output) {
        Map<String, Object> unknownProduct = decision(UUID.randomUUID(), "QUANTITY", 1);
        Map<String, Object> noPhone = decision(product(), "QUANTITY", 1);
        ((Map<String, Object>) noPhone.get("returnRecipient")).remove("phone");
        Map<String, Object> good = decision(product(), "QUANTITY", 1);

        try (var deadLetters = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            List<UUID> bad = new ArrayList<>();
            for (Map<String, Object> data : List.of(unknownProduct, noPhone)) {
                UUID eventId = UUID.randomUUID();
                bad.add(eventId);
                kafka.send(TOPIC, data.get("lotId").toString(), decided(eventId, data)).join();
            }
            kafka.send(TOPIC, good.get("lotId").toString(), decided(UUID.randomUUID(), good)).join();

            var values = new ArrayList<String>();
            await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
                deadLetters.poll(Duration.ofMillis(200)).forEach(r -> values.add(r.value()));
                for (UUID eventId : bad) {
                    assertThat(values).anyMatch(value -> value.contains(eventId.toString()));
                }
                assertThat(ordersOfLot(good.get("lotId"))).hasSize(1);
            });
            bad.forEach(eventId -> assertThat(processed(eventId)).isZero());
        }
        assertThat(ordersOfLot(unknownProduct.get("lotId"))).isEmpty();
        assertThat(ordersOfLot(noPhone.get("lotId"))).isEmpty();
        assertThat(output.getAll().lines().filter(l -> l.contains("Dead-lettering")
                && l.contains(noPhone.get("lotId").toString())))
                .singleElement().asString().contains("ERROR").contains("cause=NonRetryableEventException");
        assertThat(output.getAll().lines().filter(l -> l.contains("Dead-lettering")
                && l.contains(unknownProduct.get("lotId").toString())))
                .singleElement().asString().contains("cause=IllegalStateException");
        assertThat(output.getAll()).doesNotContain(NAME, PHONE, EMAIL, LINE1);
    }

    /** Criterion of #137: started, picked, packed and shipped like any other order. */
    @Test
    void isPickedPackedAndShippedLikeAnyOrder() throws Exception {
        UUID product = serializedProduct();
        UUID id = returned(decision(product, "SERIALIZED", 2));
        tasks.onTaskEvent(taskEvent(UUID.randomUUID(), task(id)));
        assertThat(status(id)).isEqualTo("PICKING");

        JsonNode allocation = staffGet(worker, "/" + id).body().get("pickList").get(0);
        Map<String, Object> pick = new LinkedHashMap<>();
        pick.put("version", 1);
        pick.put("allocations", List.of(entry(allocation, 2, "IU-RET-0", "IU-RET-1")));
        assertThat(pick(id, pick).status()).isEqualTo(200);
        assertThat(pack(id, parcel(List.of())).status()).isEqualTo(200);
        assertThat(ship(id, shipment()).status()).isEqualTo(200);

        assertThat(status(id)).isEqualTo("SHIPPED");
        JsonNode shipped = published(id, SHIPPED).getFirst().get("data");
        assertThat(shipped.get("orderType").asString()).isEqualTo("RETURN_TO_SELLER");
        assertThat(shipped.get("unitIds")).hasSize(2);
        assertThat(published(id, PICKED)).hasSize(1);
        assertThat(published(id, PACKED)).hasSize(1);
        JsonNode view = read(seller, "/" + id).body();
        assertThat(view.get("trackingNumber").asString()).isEqualTo("TRK-123");
    }

    /** UC-FULFILLMENT-014 AC 6 (TL-29): the values of a shipped return are final; inventory has a copy of them. */
    @Test
    void theTrackingOfAShippedReturnCannotBeCorrected() throws Exception {
        UUID id = returned(decision(product(), "QUANTITY", 1));
        JsonNode allocation = staffGet(worker, "/" + id).body().get("pickList").get(0);
        Map<String, Object> pick = new LinkedHashMap<>();
        pick.put("version", 0);
        pick.put("allocations", List.of(entry(allocation, 1)));
        assertThat(pick(id, pick).status()).isEqualTo(200);
        Map<String, Object> parcel = parcel(List.of());
        parcel.put("version", 1);
        assertThat(pack(id, parcel).status()).isEqualTo(200);
        Map<String, Object> shipment = shipment();
        shipment.put("version", 2);
        assertThat(ship(id, shipment).status()).isEqualTo(200);
        long events = outboxRows(id);

        for (String staff : List.of(staff(UUID.randomUUID(), "WAREHOUSE_MANAGER", warehouseId),
                staff(UUID.randomUUID(), "ADMIN"))) {
            var response = mvc.perform(post(OPS + "/" + id + "/correct-tracking").header("Authorization", staff)
                    .contentType("application/json")
                    .content("{\"version\":3,\"carrier\":\"UPS\",\"trackingNumber\":\"OTHER\"}"))
                    .andReturn().getResponse();
            assertThat(response.getStatus()).isEqualTo(409);
            assertThat(response.getContentAsString()).contains("INVALID_STATE_TRANSITION");
        }

        assertThat(row(id)).containsEntry("version", 3L).containsEntry("carrier", "DHL")
                .containsEntry("tracking_number", "TRK-123");
        assertThat(outboxRows(id)).isEqualTo(events);
    }

    private long outboxRows(UUID orderId) {
        return jdbc.sql("SELECT count(*) FROM outbox_event WHERE payload->>'subject' = ?")
                .param(orderId.toString()).query(Long.class).single();
    }

    /** BR-4, UC-FULFILLMENT-003 E1 and UC-FULFILLMENT-004: neither cancelled nor tried again. */
    @Test
    void cannotBeCancelledOrRetried() throws Exception {
        UUID id = returned(decision(product(), "QUANTITY", 1));
        String manager = staff(UUID.randomUUID(), "WAREHOUSE_MANAGER", warehouseId);
        String admin = staff(UUID.randomUUID(), "ADMIN");

        var bySeller = mvc.perform(post(ORDERS + "/" + id + "/cancel").header("Authorization", seller)
                .contentType("application/json").content("{\"version\":0}")).andReturn().getResponse();
        assertThat(bySeller.getStatus()).isEqualTo(409);
        assertThat(bySeller.getContentAsString()).contains("CANCELLATION_NOT_ALLOWED");
        for (String staff : List.of(manager, admin)) {
            var response = mvc.perform(post(OPS + "/" + id + "/cancel").header("Authorization", staff)
                    .contentType("application/json").content("{\"version\":0,\"reasonCode\":\"OTHER\"}"))
                    .andReturn().getResponse();
            assertThat(response.getStatus()).isEqualTo(409);
            assertThat(response.getContentAsString()).contains("CANCELLATION_NOT_ALLOWED");
        }
        assertProblem(retry(seller, id, 0), 409, "ORDER_NOT_ON_HOLD");
        assertThat(status(id)).isEqualTo("READY_FOR_PICKING");
    }

    /** BR-8 and ADR-0017: the seller's list without warehouse data, the staff list of the lot's warehouse. */
    @Test
    void appearsInTheSellerAndStaffViews() throws Exception {
        UUID id = returned(decision(product(), "QUANTITY", 1));

        assertThat(ids(read(seller, "?type=RETURN_TO_SELLER"))).containsExactly(id);
        assertThat(ids(read(seller, "?type=STANDARD"))).isEmpty();
        JsonNode view = read(seller, "/" + id).body();
        assertThat(view.has("warehouseId")).isFalse();
        assertThat(view.has("pickList")).isFalse();
        assertThat(view.has("quarantineLotId")).isFalse();
        assertThat(read(token(UUID.randomUUID(), UUID.randomUUID(), "SELLER"), "/" + id).status()).isEqualTo(404);

        assertThat(ids(staffGet(worker, "?type=RETURN_TO_SELLER"))).containsExactly(id);
        String elsewhere = staff(UUID.randomUUID(), "WAREHOUSE_WORKER", UUID.randomUUID());
        assertThat(ids(staffGet(elsewhere, "?type=RETURN_TO_SELLER"))).isEmpty();
        assertThat(staffGet(elsewhere, "/" + id).status()).isEqualTo(404);
    }
}
