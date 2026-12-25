package com.wfp.inventory.adjustment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpServer;
import com.wfp.inventory.support.StaffViewTestBase;
import com.wfp.inventory.support.TestTokens;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * UC-INVENTORY-009 (record damaged stock). attachment-service is a stub of the contract of UC-ATTACHMENT-004. "AC n" is
 * the n-th acceptance criterion of the use case.
 */
@ExtendWith(OutputCaptureExtension.class)
class DamagedAdjustmentIntegrationTest extends StaffViewTestBase {

    private static final String STOCK_TOPIC = "inventory.stock.events";
    private static final String LOT_TOPIC = "inventory.quarantine-lot.events";
    private static final String ADJUSTMENTS = "/api/v1/stock-adjustments";

    private record Call(String authorization, String body) {
    }

    private static final HttpServer ATTACHMENTS = stub();
    private static final Set<UUID> KNOWN = ConcurrentHashMap.newKeySet();
    private static final List<Call> CALLS = new CopyOnWriteArrayList<>();
    private static volatile boolean down;
    private static volatile boolean silent;

    @DynamicPropertySource
    static void attachmentService(DynamicPropertyRegistry registry) {
        registry.add("inventory.attachment.url", () -> "http://localhost:" + ATTACHMENTS.getAddress().getPort());
    }

    @AfterAll
    static void stopStub() {
        ATTACHMENTS.stop(0);
    }

    @Autowired DataSource dataSource;

    private final UUID manager = UUID.randomUUID();
    private String token;
    private UUID location;
    private UUID quarantine;
    private UUID product;

    @BeforeEach
    void aProductAndLocations() {
        down = false;
        silent = false;
        CALLS.clear();
        token = token("WAREHOUSE_MANAGER", warehouseA);
        location = location(warehouseA, "A-01");
        quarantine = typed(warehouseA, "Q-01", "QUARANTINE", true);
        product = product("MUG");
    }

    /** AC 1, 3, 6 and 9: counters, record, lot, ledger, both events and both audit entries; the staff note stays. */
    @Test
    void damagedGoodsMoveIntoANewLot(CapturedOutput output) throws Exception {
        UUID item = stock(product, location, 10, 3, "QUANTITY");
        UUID photo = attachment();

        JsonNode created = created(send(damaged(product, "DEFECTIVE", "\"quantityDelta\":-2,"
                + "\"note\":\"Ziegenbart dropped it\",\"sellerNote\":\"Cracked\",\"attachmentIds\":[\"" + photo
                + "\"]")));

        UUID id = UUID.fromString(created.path("adjustmentId").asString());
        UUID lot = UUID.fromString(created.path("quarantineLotId").asString());
        assertThat(created.path("quantityDelta").asInt()).isEqualTo(-2);
        assertThat(created.path("damageReasonCode").asString()).isEqualTo("DEFECTIVE");
        assertThat(created.path("quarantineLocationId").asString()).isEqualTo(quarantine.toString());
        assertThat(created.path("attachmentIds").valueStream().map(JsonNode::asString))
                .containsExactly(photo.toString());
        assertThat(itemCounters(item)).isEqualTo("8:3:5");
        assertThat(totals(product)).isEqualTo("8:3:5:2");
        assertThat(row("SELECT * FROM quarantine_lot WHERE id = ?", lot))
                .containsEntry("source_type", "ADJUSTMENT").containsEntry("source_adjustment_id", id)
                .containsEntry("source_shipment_id", null).containsEntry("quantity", 2)
                .containsEntry("status", "AWAITING_DECISION").containsEntry("location_id", quarantine)
                .containsEntry("warehouse_id", warehouseA).containsEntry("seller_id", seller)
                .containsEntry("created_by", manager);
        assertThat((String) row("SELECT lot_number FROM quarantine_lot WHERE id = ?", lot).get("lot_number"))
                .matches("QL-[0-9]{8}");
        assertThat(row("SELECT * FROM quarantine_lot_reason WHERE lot_id = ?", lot))
                .containsEntry("reason_code", "DEFECTIVE").containsEntry("quantity", 2)
                .containsEntry("note", "Cracked");
        assertThat(jdbc.sql("""
                        SELECT movement_type || ' ' || on_hand_delta || ' ' || quarantined_delta || ' '
                               || location_id || ' ' || source_type FROM stock_movement
                        WHERE source_id = ? ORDER BY movement_type""")
                .param(id).query(String.class).list()).containsExactly(
                "ADJUSTMENT -2 0 " + location + " STOCK_ADJUSTMENT",
                "QUARANTINE_IN 0 2 " + quarantine + " STOCK_ADJUSTMENT");

        JsonNode adjusted = single(product, STOCK_TOPIC);
        assertThat(adjusted.path("type").asString()).isEqualTo("inventory.StockAdjusted.v1");
        JsonNode data = adjusted.path("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("adjustmentId", "sellerId", "productId", "sku",
                "warehouseId", "locationId", "quantityDelta", "units", "reasonCode", "damageReasonCode", "sellerNote",
                "attachmentIds", "quarantineLotId", "adjustedByUserId", "adjustedAt");
        assertThat(data.path("locationId").asString()).isEqualTo(location.toString());
        assertThat(data.path("quantityDelta").asInt()).isEqualTo(-2);
        assertThat(data.path("reasonCode").asString()).isEqualTo("DAMAGED");
        assertThat(data.path("damageReasonCode").asString()).isEqualTo("DEFECTIVE");
        assertThat(data.path("quarantineLotId").asString()).isEqualTo(lot.toString());
        assertThat(data.path("attachmentIds").get(0).asString()).isEqualTo(photo.toString());

        JsonNode lotEvent = single(lot, LOT_TOPIC);
        assertThat(lotEvent.path("type").asString()).isEqualTo("inventory.QuarantineLotCreated.v1");
        assertThat(lotEvent.path("sellerid").asString()).isEqualTo(seller.toString());
        JsonNode lotData = lotEvent.path("data");
        assertThat(lotData.propertyNames()).containsExactlyInAnyOrder("lotId", "lotNumber", "sellerId",
                "warehouseId", "locationId", "locationCode", "productId", "sku", "trackingMode", "quantity", "units",
                "sourceType", "sourceAdjustmentId", "reasons", "attachmentIds", "createdAt");
        assertThat(lotData.path("sourceType").asString()).isEqualTo("ADJUSTMENT");
        assertThat(lotData.path("sourceAdjustmentId").asString()).isEqualTo(id.toString());
        assertThat(lotData.path("locationId").asString()).isEqualTo(quarantine.toString());
        assertThat(lotData.path("locationCode").asString()).isEqualTo("Q-01");
        assertThat(lotData.path("quantity").asInt()).isEqualTo(2);
        assertThat(lotData.path("reasons")).isEqualTo(json.readTree(
                "[{\"reasonCode\":\"DEFECTIVE\",\"quantity\":2,\"note\":\"Cracked\"}]"));

        JsonNode audit = single(id, "audit.events").path("data");
        assertThat(audit.path("action").asString()).isEqualTo("STOCK_ADJUSTED");
        assertThat(audit.path("warehouseId").asString()).isEqualTo(warehouseA.toString());
        assertThat(audit.path("details").propertyNames()).containsExactlyInAnyOrder("sku", "quantityDelta",
                "reasonCode", "damageReasonCode", "lotNumber");
        JsonNode lotAudit = single(lot, "audit.events").path("data");
        assertThat(lotAudit.path("action").asString()).isEqualTo("QUARANTINE_LOT_CREATED");
        assertThat(lotAudit.path("actorId").asString()).isEqualTo(manager.toString());
        assertThat(lotAudit.path("warehouseId").asString()).isEqualTo(warehouseA.toString());
        assertThat(lotAudit.path("details").propertyNames()).containsExactlyInAnyOrder("lotNumber", "sku",
                "quantity", "sourceType");

        JsonNode sellerView = body(sellerToken(), "/api/v1/quarantine-lots/{id}", lot);
        assertThat(sellerView.path("sourceType").asString()).isEqualTo("ADJUSTMENT");
        assertThat(sellerView.path("reasons").get(0).path("note").asString()).isEqualTo("Cracked");
        assertThat(sellerView.path("attachmentIds").get(0).asString()).isEqualTo(photo.toString());
        assertThat(sellerView.has("sourceShipmentNumber")).isFalse();
        assertThat(sellerView.toString()).doesNotContain("Ziegenbart", manager.toString(), warehouseA.toString(),
                quarantine.toString(), location.toString(), "Q-01");
        assertThat(values(body(sellerToken(), "/api/v1/quarantine-lots?productId=" + product), "lotId"))
                .containsExactly(lot.toString());
        JsonNode staffView = body(token, "/api/v1/ops/quarantine-lots/{id}", lot);
        assertThat(staffView.path("sourceAdjustmentId").asString()).isEqualTo(id.toString());
        assertThat(staffView.path("locationCode").asString()).isEqualTo("Q-01");

        assertThat(adjusted.toString() + lotEvent + single(id, "audit.events") + single(lot, "audit.events"))
                .doesNotContain("Ziegenbart");
        assertThat(output.getAll()).doesNotContain("Ziegenbart");
        assertThat(CALLS).hasSize(1);
        assertThat(CALLS.getFirst().authorization()).isEqualTo(token);
        assertThat(json.readTree(CALLS.getFirst().body())).isEqualTo(json.readTree(
                "{\"sellerId\":\"" + seller + "\",\"attachmentIds\":[\"" + photo + "\"]}"));
    }

    /** AC 2 and 3, E9: the named units become QUARANTINED at the quarantine location; A1: no photos, no call. */
    @Test
    void damagedUnitsBelongToTheNewLot() throws Exception {
        down = true;
        UUID phone = serialized();
        UUID item = stock(phone, location, 3, 1, "SERIALIZED");
        UUID first = unitAt(phone, warehouseA, location, "IU0000009001", "AVAILABLE", "2026-01-01T00:00:00Z");
        UUID second = unitAt(phone, warehouseA, location, "IU0000009002", "AVAILABLE", "2026-01-01T00:00:00Z");
        reservedUnit(phone, "IU0000009003");

        problem(send(units(phone, "DAMAGED", "IU0000009001", "IU0000009003")), 422, "RESERVED_STOCK_PROTECTED");
        problem(send(units(phone, "DAMAGED", "IU0000009001", "IU0000009099")), 422, "UNKNOWN_UNIT_BARCODE");
        assertNothingDamaged(phone);
        JsonNode created = created(send(units(phone, "DAMAGED", "IU0000009001", "IU0000009002")));

        UUID id = UUID.fromString(created.path("adjustmentId").asString());
        UUID lot = UUID.fromString(created.path("quarantineLotId").asString());
        assertThat(created.path("units").valueStream().map(u -> u.path("toStatus").asString()))
                .containsExactly("QUARANTINED", "QUARANTINED");
        for (UUID unit : List.of(first, second)) {
            assertThat(row("SELECT * FROM inventory_unit WHERE id = ?", unit))
                    .containsEntry("status", "QUARANTINED").containsEntry("location_id", quarantine)
                    .containsEntry("quarantine_lot_id", lot).containsEntry("quarantine_reason_code", "DAMAGED")
                    .containsEntry("updated_by", manager);
            assertThat(row("SELECT * FROM inventory_unit_history WHERE unit_id = ?", unit))
                    .containsEntry("from_status", "AVAILABLE").containsEntry("to_status", "QUARANTINED")
                    .containsEntry("location_id", quarantine).containsEntry("cause", "ADJUSTMENT")
                    .containsEntry("cause_id", id);
        }
        assertThat(itemCounters(item)).isEqualTo("1:1:0");
        assertThat(totals(phone)).isEqualTo("1:1:0:2");
        JsonNode adjusted = single(phone, STOCK_TOPIC).path("data");
        assertThat(adjusted.path("units").size()).isEqualTo(2);
        assertThat(adjusted.path("attachmentIds").isEmpty()).isTrue();
        assertThat(adjusted.has("sellerNote")).isFalse();
        JsonNode lotData = single(lot, LOT_TOPIC).path("data");
        assertThat(lotData.path("units").valueStream().map(u -> u.path("barcode").asString() + " "
                + u.path("reasonCode").asString()))
                .containsExactlyInAnyOrder("IU0000009001 DAMAGED", "IU0000009002 DAMAGED");
        assertThat(lotData.path("reasons").get(0).has("note")).isFalse();
        assertThat(body(sellerToken(), "/api/v1/quarantine-lots/{id}", lot).path("units").size()).isEqualTo(2);
        assertThat(CALLS).isEmpty();
    }

    /** AC 4, E6a, TL-35: only an active quarantine location of the same warehouse; nothing changes otherwise. */
    @Test
    void theQuarantineLocationIsRequired() throws Exception {
        UUID item = stock(product, location, 5, 0, "QUANTITY");
        UUID storage = location(warehouseA, "A-02");
        UUID inactive = typed(warehouseA, "Q-02", "QUARANTINE", false);
        UUID elsewhere = typed(warehouseB, "Q-03", "QUARANTINE", true);
        String both = token("WAREHOUSE_MANAGER", warehouseA, warehouseB);
        UUID photo = attachment();

        for (String target : Arrays.asList(null, storage.toString(), inactive.toString(), elsewhere.toString(),
                UUID.randomUUID().toString())) {
            for (String photos : List.of("", ",\"attachmentIds\":[\"" + photo + "\"]")) {
                problem(send(both, key(), damagedAt(location, target,
                                "\"damageReasonCode\":\"DAMAGED\",\"quantityDelta\":-1,\"note\":\"n\"" + photos)),
                        422, "QUARANTINE_LOCATION_REQUIRED");
            }
        }

        assertThat(itemCounters(item)).isEqualTo("5:0:5");
        assertNothingDamaged(product);
        assertThat(CALLS).isEmpty();
    }

    /** E6 and OD-3 of issue #151: the source is an active STORAGE location in scope. */
    @Test
    void theSourceIsAStorageLocation() throws Exception {
        UUID packing = typed(warehouseA, "P-01", "PACKING", true);
        UUID inactive = typed(warehouseA, "A-03", "STORAGE", false);
        UUID foreign = location(warehouseB, "B-01");

        for (UUID source : List.of(packing, quarantine, inactive, foreign)) {
            problem(send(damagedAt(source, quarantine.toString(),
                    "\"damageReasonCode\":\"DAMAGED\",\"quantityDelta\":-1,\"note\":\"n\"")), 422,
                    "INVALID_LOCATION");
        }
        assertNothingDamaged(product);
    }

    /** AC 5, 7, E4, E5, E10: the damage fields and their limits. */
    @Test
    void theDamageFieldsAreChecked() throws Exception {
        stock(product, location, 5, 0, "QUANTITY");
        String base = "\"quantityDelta\":-1,\"note\":\"n\"";

        problem(send(damagedAt(location, quarantine.toString(), base)), 422, "DAMAGE_REASON_REQUIRED");
        problem(send(damaged(product, "OTHER", base)), 422, "REJECTION_NOTE_REQUIRED");
        problem(send(damaged(product, "OTHER", base + ",\"sellerNote\":\"  \"")), 422, "REJECTION_NOTE_REQUIRED");
        String eleven = IntStream.range(0, 11).mapToObj(n -> "\"" + UUID.randomUUID() + "\"")
                .collect(Collectors.joining(","));
        UUID photo = UUID.randomUUID();
        for (String fields : List.of(
                base + ",\"attachmentIds\":[" + eleven + "]",
                base + ",\"attachmentIds\":[null]",
                base + ",\"attachmentIds\":[\"" + photo + "\",\"" + photo + "\"]",
                "\"quantityDelta\":-1",
                "\"quantityDelta\":-1,\"note\":\"  \"",
                "\"quantityDelta\":1,\"note\":\"n\"",
                "\"quantityDelta\":0,\"note\":\"n\"",
                "\"quantityDelta\":-100001,\"note\":\"n\"",
                "\"note\":\"n\"")) {
            problem(send(damaged(product, "DAMAGED", fields)), 422, "VALIDATION_FAILED");
        }
        problem(send(damaged(product, "BROKEN", base)), 422, "VALIDATION_FAILED");
        for (String field : List.of("\"damageReasonCode\":\"DAMAGED\"", "\"attachmentIds\":[\"" + photo + "\"]",
                "\"quarantineLocationId\":\"" + quarantine + "\"")) {
            problem(send("{\"productId\":\"%s\",\"locationId\":\"%s\",\"reasonCode\":\"LOST\",%s,%s}"
                    .formatted(product, location, base, field)), 422, "VALIDATION_FAILED");
        }
        assertNothingDamaged(product);
        assertThat(CALLS).isEmpty();

        created(send(damaged(product, "OTHER", base + ",\"sellerNote\":\"Smells\",\"attachmentIds\":[]")));
    }

    /** E8 and BR-1: reserved stock and the zero line hold. */
    @Test
    void reservedStockIsNeverTaken() throws Exception {
        UUID item = stock(product, location, 5, 3, "QUANTITY");

        problem(send(damaged(product, "DAMAGED", "\"quantityDelta\":-3,\"note\":\"n\"")), 422,
                "RESERVED_STOCK_PROTECTED");
        problem(send(damaged(product, "DAMAGED", "\"quantityDelta\":-6,\"note\":\"n\"")), 422,
                "NEGATIVE_STOCK_NOT_ALLOWED");

        assertThat(itemCounters(item)).isEqualTo("5:3:2");
        assertNothingDamaged(product);
    }

    /** AC 8, E7: a foreign or deleted photo is named; attachment-service down stores nothing and frees the key. */
    @Test
    void thePhotosMustPassAttachmentService() throws Exception {
        stock(product, location, 5, 0, "QUANTITY");
        UUID photo = attachment();
        UUID foreign = UUID.randomUUID(); // unknown to the stub, like another seller's photo
        String key = key();

        JsonNode invalid = problem(send(token, key, withPhotos(photo, foreign)), 422, "INVALID_ATTACHMENT");
        assertThat(invalid.path("errors").get(0).path("field").asString()).isEqualTo("attachmentIds[1]");
        down = true;
        problem(send(token, key, withPhotos(photo)), 503, "SERVICE_UNAVAILABLE");
        down = false;
        silent = true; // an answer that does not speak of every ID is no answer
        problem(send(token, key, withPhotos(photo)), 503, "SERVICE_UNAVAILABLE");
        assertThat(totals(product)).isEqualTo("5:0:5:0");
        assertNothingDamaged(product);

        silent = false;
        created(send(token, key, withPhotos(photo)));
    }

    /** E11: a replay answers as before without asking attachment-service again. */
    @Test
    void aReplayNeitherChecksThePhotosNorDamagesAgain() throws Exception {
        stock(product, location, 5, 0, "QUANTITY");
        String body = withPhotos(attachment());
        String key = key();
        JsonNode first = created(send(token, key, body));
        down = true;
        KNOWN.clear();

        var replay = send(token, key, body);

        assertThat(replay.getStatus()).isEqualTo(201);
        assertThat(json.readTree(replay.getContentAsString())).isEqualTo(first);
        assertThat(CALLS).hasSize(1);
        assertThat(totals(product)).isEqualTo("4:0:4:1");
        assertThat(events(product, STOCK_TOPIC)).hasSize(1);
        problem(send(token, key, damaged(product, "DAMAGED", "\"quantityDelta\":-1,\"note\":\"n\"")), 422,
                "IDEMPOTENCY_KEY_REUSED");
    }

    /** AC 10: without the lot's event nothing is kept, also not the adjustment and the counters. */
    @Test
    void allOrNothing() throws Exception {
        UUID phone = serialized();
        UUID unit = unitAt(phone, warehouseA, location, "IU0000009011", "AVAILABLE", "2026-01-01T00:00:00Z");
        UUID item = stock(phone, location, 1, 0, "SERIALIZED");
        String key = key();
        String body = units(phone, "DAMAGED", "IU0000009011");
        executeAsOwner("""
                CREATE FUNCTION fail_damage() RETURNS trigger LANGUAGE plpgsql AS
                'BEGIN RAISE EXCEPTION ''injected''; END';
                CREATE TRIGGER fail_damage BEFORE INSERT ON outbox_event FOR EACH ROW
                WHEN (NEW.topic = 'inventory.stock.events' AND NEW.subject = '%s')
                EXECUTE FUNCTION fail_damage()""".formatted(phone));
        try {
            assertThat(send(token, key, body).getStatus()).isEqualTo(500);
        } finally {
            executeAsOwner("DROP TRIGGER fail_damage ON outbox_event; DROP FUNCTION fail_damage()");
        }
        assertThat(itemCounters(item)).isEqualTo("1:0:1");
        assertThat(totals(phone)).isEqualTo("1:0:1:0");
        assertThat(row("SELECT * FROM inventory_unit WHERE id = ?", unit)).containsEntry("status", "AVAILABLE")
                .containsEntry("quarantine_lot_id", null);
        assertNothingDamaged(phone);

        created(send(token, key, body));
    }

    /** UC-INVENTORY-018: the decrease can raise the low stock alert. */
    @Test
    void theAlertFollowsTheDecrease() throws Exception {
        stock(product, location, 6, 0, "QUANTITY");
        threshold(product, seller, 5, "OK");

        created(send(damaged(product, "DAMAGED", "\"quantityDelta\":-2,\"note\":\"n\"")));

        assertThat(events(product, STOCK_TOPIC).stream().map(e -> e.path("type").asString()))
                .containsExactly("inventory.StockAdjusted.v1", "inventory.LowStockDetected.v1");
    }

    /** Two managers at the same moment, both held at the product's row lock: the stock is taken once. */
    @Test
    void simultaneousDamagesSeeEachOther() throws Exception {
        stock(product, location, 3, 0, "QUANTITY");
        String body = damaged(product, "DAMAGED", "\"quantityDelta\":-2,\"note\":\"n\"");

        List<MockHttpServletResponse> responses;
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<MockHttpServletResponse>> calls = new ArrayList<>();
            try (Connection holder = dataSource.getConnection()) {
                holder.setAutoCommit(false);
                try (PreparedStatement statement = holder.prepareStatement(
                        "SELECT 1 FROM product_stock WHERE product_id = ? FOR UPDATE")) {
                    statement.setObject(1, product);
                    statement.executeQuery();
                }
                for (int caller = 0; caller < 2; caller++) {
                    calls.add(pool.submit(() -> send(body)));
                }
                await().atMost(Duration.ofSeconds(30)).until(() -> jdbc.sql("""
                                SELECT count(*) FROM pg_stat_activity
                                WHERE datname = current_database() AND wait_event_type = 'Lock'""")
                        .query(Long.class).single() == 2);
                holder.commit();
            }
            responses = List.of(calls.get(0).get(), calls.get(1).get());
        }

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(201, 422);
        assertThat(totals(product)).isEqualTo("1:0:1:2");
        assertThat(jdbc.sql("SELECT count(*) FROM quarantine_lot WHERE product_id = ?").param(product)
                .query(Long.class).single()).isEqualTo(1);
    }

    /** BR-4: the lot follows the normal life cycle; the seller decides and staff dispose of it. */
    @Test
    void aDamagedLotIsDecidedAndDisposedLikeAnyOther() throws Exception {
        stock(product, location, 2, 0, "QUANTITY");
        String lot = created(send(damaged(product, "EXPIRED", "\"quantityDelta\":-2,\"note\":\"n\"")))
                .path("quarantineLotId").asString();

        assertThat(post("/api/v1/quarantine-lots/" + lot + "/decide", sellerToken(),
                "{\"version\":0,\"decision\":\"DISPOSE\"}").getStatus()).isEqualTo(200);
        assertThat(post("/api/v1/ops/quarantine-lots/" + lot + "/record-disposal", token, "{\"version\":1}")
                .getStatus()).isEqualTo(200);

        assertThat(totals(product)).isEqualTo("0:0:0:0");
        List<JsonNode> events = events(UUID.fromString(lot), LOT_TOPIC);
        assertThat(events).hasSize(3);
        assertThat(events.getLast().path("data").path("sourceAdjustmentId").isMissingNode()).isFalse();
    }

    /**
     * The limit of issue #148 holds for a damage too: with the longest ASCII manufacturer serial and damage code both
     * events of 2 000 units stay below Kafka's default record size.
     */
    @Test
    void twoThousandDamagedUnitsFitIntoTheEvents() throws Exception {
        UUID phone = serialized();
        stock(phone, location, 2000, 0, "SERIALIZED");
        jdbc.sql("""
                        INSERT INTO inventory_unit (id, barcode, manufacturer_serial, seller_id, product_id,
                                                    warehouse_id, location_id, status, source_shipment_id)
                        SELECT gen_random_uuid(), 'IU' || lpad((8000000000 + n)::text, 10, '0'), repeat('S', 128), ?, ?,
                               ?, ?, 'AVAILABLE', gen_random_uuid()
                        FROM generate_series(1, 2000) n""")
                .params(seller, phone, warehouseA, location).update();
        String[] barcodes = IntStream.rangeClosed(1, 2000).mapToObj(n -> "IU" + (8_000_000_000L + n))
                .toArray(String[]::new);

        String lot = created(send(units(phone, "MISSING_PARTS", "DAMAGED", barcodes))).path("quarantineLotId")
                .asString();

        for (String subject : List.of(phone.toString(), lot)) {
            assertThat(jdbc.sql("""
                            SELECT max(octet_length(payload::text)) FROM outbox_event
                            WHERE subject = ? AND topic <> 'audit.events'""")
                    .param(subject).query(Integer.class).single()).isLessThan(1_000_000);
        }
    }

    /** AC 11, E1, E2: managers only. */
    @Test
    void onlyManagersRecordDamage() throws Exception {
        String body = withPhotos(attachment());

        problem(send(null, key(), body), 401, "UNAUTHENTICATED");
        for (String other : List.of(sellerToken(), admin(), token("WAREHOUSE_WORKER", warehouseA))) {
            problem(send(other, key(), body), 403, "ACCESS_DENIED");
        }
        problem(send(damaged(UUID.randomUUID(), "DAMAGED", "\"quantityDelta\":-1,\"note\":\"n\"")), 404,
                "RESOURCE_NOT_FOUND");
        assertThat(CALLS).isEmpty();
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/internal/v1/attachment-validations", exchange -> {
                String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                CALLS.add(new Call(exchange.getRequestHeaders().getFirst("Authorization"), request));
                var ids = java.util.regex.Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
                        .matcher(request.substring(request.indexOf('[')));
                String answer = ids.results().map(m -> "{\"attachmentId\":\"" + m.group() + "\",\"valid\":"
                        + KNOWN.contains(UUID.fromString(m.group())) + "}").collect(Collectors.joining(",", "[", "]"));
                byte[] bytes = (silent ? "[]" : answer).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(down ? 500 : 200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static UUID attachment() {
        UUID id = UUID.randomUUID();
        KNOWN.add(id);
        return id;
    }

    private UUID typed(UUID warehouseId, String code, String type, boolean active) {
        UUID id = location(warehouseId, code);
        jdbc.sql("UPDATE location_summary SET type = ?, active = ? WHERE location_id = ?").params(type, active, id)
                .update();
        return id;
    }

    private UUID serialized() {
        return product(seller, "PHONE-" + UUID.randomUUID(), "Phone", "SERIALIZED", true);
    }

    /** A stock item whose counters are part of the product totals. */
    private UUID stock(UUID productId, UUID locationId, int onHand, int reserved, String mode) {
        jdbc.sql("INSERT INTO product_stock (product_id, seller_id) VALUES (?, ?) ON CONFLICT DO NOTHING")
                .params(productId, seller).update();
        jdbc.sql("UPDATE product_stock SET on_hand = on_hand + ?, reserved = reserved + ? WHERE product_id = ?")
                .params(onHand, reserved, productId).update();
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO stock_item (id, seller_id, product_id, tracking_mode, warehouse_id, location_id,
                                                on_hand, reserved)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, seller, productId, mode, warehouseA, locationId, onHand, reserved).update();
        return id;
    }

    private void reservedUnit(UUID productId, String barcode) {
        UUID reservation = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO reservation (id, fulfillment_order_id, seller_id, warehouse_id, recipient_country,
                                                 reserved_at)
                        VALUES (?, ?, ?, ?, 'DE', now())""")
                .params(reservation, UUID.randomUUID(), seller, warehouseA).update();
        jdbc.sql("""
                        INSERT INTO inventory_unit (id, barcode, seller_id, product_id, warehouse_id, location_id,
                                                    status, current_reservation_id, source_shipment_id)
                        VALUES (?, ?, ?, ?, ?, ?, 'RESERVED', ?, ?)""")
                .params(UUID.randomUUID(), barcode, seller, productId, warehouseA, location, reservation,
                        UUID.randomUUID())
                .update();
    }

    private Map<String, Object> row(String sql, UUID id) {
        return jdbc.sql(sql).param(id).query().singleRow();
    }

    private String itemCounters(UUID item) {
        return jdbc.sql("SELECT on_hand || ':' || reserved || ':' || available FROM stock_item WHERE id = ?")
                .param(item).query(String.class).single();
    }

    /** onHand, reserved, available and quarantined of the product. */
    private String totals(UUID productId) {
        return jdbc.sql("""
                        SELECT on_hand || ':' || reserved || ':' || available || ':' || quarantined
                        FROM product_stock WHERE product_id = ?""")
                .param(productId).query(String.class).single();
    }

    private void assertNothingDamaged(UUID productId) {
        for (String table : List.of("stock_adjustment", "stock_movement", "quarantine_lot")) {
            assertThat(jdbc.sql("SELECT count(*) FROM " + table + " WHERE product_id = ?").param(productId)
                    .query(Long.class).single()).as(table).isZero();
        }
        assertThat(events(productId, STOCK_TOPIC)).isEmpty();
    }

    private String withPhotos(UUID... ids) {
        return damaged(product, "DAMAGED", "\"quantityDelta\":-1,\"note\":\"n\",\"attachmentIds\":["
                + Arrays.stream(ids).map(id -> "\"" + id + "\"").collect(Collectors.joining(",")) + "]");
    }

    private String damaged(UUID productId, String damageReason, String fields) {
        return ("{\"productId\":\"%s\",\"locationId\":\"%s\",\"reasonCode\":\"DAMAGED\","
                + "\"damageReasonCode\":\"%s\",\"quarantineLocationId\":\"%s\",%s}")
                .formatted(productId, location, damageReason, quarantine, fields);
    }

    /** Without a damage reason unless {@code fields} has one; a null target leaves the quarantine location out. */
    private String damagedAt(UUID source, String target, String fields) {
        return "{\"productId\":\"%s\",\"locationId\":\"%s\",\"reasonCode\":\"DAMAGED\",%s%s}".formatted(product,
                source, target == null ? "" : "\"quarantineLocationId\":\"" + target + "\",", fields);
    }

    private String units(UUID productId, String damageReason, String... barcodes) {
        return units(productId, damageReason, "DAMAGED", barcodes);
    }

    private String units(UUID productId, String damageReason, String reason, String[] barcodes) {
        String list = Arrays.stream(barcodes).map(b -> "\"" + b + "\"").collect(Collectors.joining(","));
        return ("{\"productId\":\"%s\",\"locationId\":\"%s\",\"reasonCode\":\"%s\",\"damageReasonCode\":\"%s\","
                + "\"quarantineLocationId\":\"%s\",\"unitBarcodes\":[%s],\"note\":\"n\"}")
                .formatted(productId, location, reason, damageReason, quarantine, list);
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private String token(String role, UUID... warehouses) {
        return "Bearer " + TestTokens.token(manager.toString(), List.of(role), null,
                Arrays.stream(warehouses).map(UUID::toString).toList());
    }

    private MockHttpServletResponse send(String body) throws Exception {
        return send(token, key(), body);
    }

    private MockHttpServletResponse send(String authorization, String key, String body) throws Exception {
        var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(ADJUSTMENTS)
                .contentType(MediaType.APPLICATION_JSON).content(body).header("Idempotency-Key", key);
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private MockHttpServletResponse post(String uri, String authorization, String body) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(uri)
                .contentType(MediaType.APPLICATION_JSON).content(body).header("Authorization", authorization)
                .header("Idempotency-Key", key())).andReturn().getResponse();
    }

    private JsonNode created(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        return json.readTree(response.getContentAsString());
    }

    private JsonNode problem(MockHttpServletResponse response, int status, String code) throws Exception {
        JsonNode problem = json.readTree(response.getContentAsString());
        assertThat(response.getStatus()).as(problem.toString()).isEqualTo(status);
        assertThat(problem.path("code").asString()).isEqualTo(code);
        return problem;
    }

    private JsonNode single(UUID subject, String topic) {
        List<JsonNode> events = events(subject, topic);
        assertThat(events).hasSize(1);
        return events.getFirst();
    }

    private List<JsonNode> events(UUID subject, String topic) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? AND topic = ? ORDER BY seq")
                .params(subject.toString(), topic).query(String.class).list().stream().map(json::readTree).toList();
    }
}
