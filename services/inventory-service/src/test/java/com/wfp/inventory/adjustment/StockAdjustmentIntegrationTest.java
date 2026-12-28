package com.wfp.inventory.adjustment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.wfp.inventory.support.StaffViewTestBase;
import com.wfp.inventory.support.TestTokens;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/** UC-INVENTORY-008 (adjust stock), UC-INVENTORY-010 (staff view) and the history of UC-INVENTORY-001. */
@ExtendWith(OutputCaptureExtension.class)
class StockAdjustmentIntegrationTest extends StaffViewTestBase {

    private static final String TOPIC = "inventory.stock.events";
    private static final String ADJUSTMENTS = "/api/v1/stock-adjustments";
    private static final String HISTORY = "/api/v1/stock-summaries/{id}/adjustments";

    @Autowired DataSource dataSource;

    private final UUID manager = UUID.randomUUID();
    private UUID location;
    private UUID product;

    @BeforeEach
    void aProduct() {
        location = location(warehouseA, "A-01");
        product = product("MUG");
    }

    /** UC-INVENTORY-008 criteria 1, 9 and 10: counters, record, ledger, event and audit entry. */
    @Test
    void aCountCorrectionLowersTheStockAndIsAnnounced() throws Exception {
        UUID item = stock(product, warehouseA, location, 10, 3);

        var response = send(body(product, location, "COUNT_CORRECTION",
                "\"quantityDelta\":-2,\"note\":\"Recount by Ziegenbart\",\"sellerNote\":\"Counted again\""));

        JsonNode created = created(response);
        UUID id = UUID.fromString(created.path("adjustmentId").asString());
        assertThat(response.getHeader("Location")).isEqualTo(ADJUSTMENTS + "/" + id);
        assertThat(created.path("quantityDelta").asInt()).isEqualTo(-2);
        assertThat(created.path("locationCode").asString()).isEqualTo("A-01");
        assertThat(created.path("note").asString()).isEqualTo("Recount by Ziegenbart");
        assertThat(created.path("units").size()).isZero();
        assertThat(counters(item)).isEqualTo("8:3:5");
        assertThat(totals(product)).isEqualTo("8:3:5");
        assertThat(jdbc.sql("SELECT * FROM stock_adjustment WHERE id = ?").param(id).query().singleRow())
                .containsEntry("seller_id", seller).containsEntry("created_by", manager)
                .containsEntry("warehouse_id", warehouseA).containsEntry("stock_item_id", item)
                .containsEntry("quantity_delta", -2).containsEntry("seller_note", "Counted again");
        assertThat(jdbc.sql("SELECT * FROM stock_movement WHERE source_id = ?").param(id).query().singleRow())
                .containsEntry("movement_type", "ADJUSTMENT").containsEntry("source_type", "STOCK_ADJUSTMENT")
                .containsEntry("on_hand_delta", -2).containsEntry("reserved_delta", 0)
                .containsEntry("stock_item_id", item).containsEntry("created_by", manager);

        JsonNode envelope = event(product);
        assertThat(envelope.path("type").asString()).isEqualTo("inventory.StockAdjusted.v1");
        assertThat(envelope.path("subject").asString()).isEqualTo(product.toString());
        assertThat(envelope.path("sellerid").asString()).isEqualTo(seller.toString());
        JsonNode data = envelope.path("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("adjustmentId", "sellerId", "productId", "sku",
                "warehouseId", "locationId", "quantityDelta", "units", "reasonCode", "sellerNote", "adjustedByUserId",
                "adjustedAt");
        assertThat(data.path("adjustmentId").asString()).isEqualTo(id.toString());
        assertThat(data.path("sellerId").asString()).isEqualTo(seller.toString());
        assertThat(data.path("productId").asString()).isEqualTo(product.toString());
        assertThat(data.path("sku").asString()).isEqualTo("MUG");
        assertThat(data.path("warehouseId").asString()).isEqualTo(warehouseA.toString());
        assertThat(data.path("locationId").asString()).isEqualTo(location.toString());
        assertThat(data.path("quantityDelta").asInt()).isEqualTo(-2);
        assertThat(data.path("units").size()).isZero();
        assertThat(data.path("reasonCode").asString()).isEqualTo("COUNT_CORRECTION");
        assertThat(data.path("sellerNote").asString()).isEqualTo("Counted again");
        assertThat(data.path("adjustedByUserId").asString()).isEqualTo(manager.toString());
        assertThat(data.path("adjustedAt").asString()).matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}Z");

        JsonNode audit = events(id, "audit.events").getFirst().path("data");
        assertThat(audit.path("action").asString()).isEqualTo("STOCK_ADJUSTED");
        assertThat(audit.path("actorId").asString()).isEqualTo(manager.toString());
        assertThat(audit.path("sellerId").asString()).isEqualTo(seller.toString());
        assertThat(audit.path("warehouseId").asString()).isEqualTo(warehouseA.toString());
        assertThat(audit.path("resourceType").asString()).isEqualTo("STOCK_ADJUSTMENT");
        assertThat(audit.path("details").propertyNames())
                .containsExactlyInAnyOrder("sku", "quantityDelta", "reasonCode");
    }

    /** Criterion 2 and BR-2: reserved stock and the zero line hold; nothing is written. */
    @Test
    void aDecreaseNeverTakesReservedOrMissingStock() throws Exception {
        UUID item = stock(product, warehouseA, location, 10, 3);
        for (String reason : List.of("COUNT_CORRECTION", "LOST")) {
            problem(send(quantity(reason, -8)), 422, "RESERVED_STOCK_PROTECTED");
            problem(send(quantity(reason, -10)), 422, "RESERVED_STOCK_PROTECTED");
            problem(send(quantity(reason, -11)), 422, "NEGATIVE_STOCK_NOT_ALLOWED");
        }
        // a location that never held the product
        problem(send(body(product, location(warehouseA, "A-02"), "LOST", "\"quantityDelta\":-1,\"note\":\"n\"")), 422,
                "NEGATIVE_STOCK_NOT_ALLOWED");
        assertThat(counters(item)).isEqualTo("10:3:7");
        assertNothingAdjusted(product);
        assertThat(jdbc.sql("SELECT count(*) FROM stock_item WHERE product_id = ?").param(product)
                .query(Long.class).single()).isEqualTo(1);

        created(send(quantity("LOST", -7))); // exactly what is available
        assertThat(counters(item)).isEqualTo("3:3:0");
    }

    /** A1 and A2: an increase at a location without stock creates the stock item. */
    @Test
    void foundAndAPositiveCorrectionAddStock() throws Exception {
        UUID empty = location(warehouseA, "A-09");

        created(send(body(product, empty, "FOUND", "\"quantityDelta\":4,\"note\":\"Behind a shelf\"")));
        JsonNode second = created(send(body(product, location, "COUNT_CORRECTION",
                "\"quantityDelta\":100000,\"note\":\"n\",\"sellerNote\":\"  \"")));

        assertThat(second.path("sellerNote").isMissingNode()).isTrue();
        assertThat(totals(product)).isEqualTo("100004:0:100004");
        assertThat(jdbc.sql("SELECT on_hand FROM stock_item WHERE location_id = ?").param(empty)
                .query(Integer.class).single()).isEqualTo(4);
        assertThat(events(product, TOPIC).get(1).path("data").propertyNames()).doesNotContain("sellerNote", "note");
    }

    /** Criterion 3, E5: also with barcodes or a delta. */
    @Test
    void aSerializedProductIsNotCountCorrected() throws Exception {
        UUID phone = serialized();
        for (String fields : List.of("\"quantityDelta\":-1,\"note\":\"n\"", "\"unitBarcodes\":[\"IU1\"],\"note\":\"n\"")) {
            problem(send(body(phone, location, "COUNT_CORRECTION", fields)), 422,
                    "COUNT_CORRECTION_NOT_ALLOWED_FOR_SERIALIZED");
        }
        assertNothingAdjusted(phone);
    }

    /** Criterion 4 and BR-9: two available units are lost; barcodes are trimmed and case-sensitive. */
    @Test
    void lostUnitsLeaveTheStock() throws Exception {
        UUID phone = serialized();
        UUID item = stock(phone, warehouseA, location, 3, 0, "SERIALIZED");
        UUID first = unitAt(phone, warehouseA, location, "IU0000000001", "AVAILABLE", "2026-01-01T00:00:00Z");
        UUID second = unitAt(phone, warehouseA, location, "IU0000000002", "AVAILABLE", "2026-01-01T00:00:00Z");
        unitAt(phone, warehouseA, location, "IU0000000003", "AVAILABLE", "2026-01-01T00:00:00Z");

        problem(send(units(phone, location, "LOST", "iu0000000001")), 422, "UNKNOWN_UNIT_BARCODE");
        JsonNode created = created(send(units(phone, location, "LOST", " IU0000000001 ", "IU0000000002")));

        assertThat(created.path("quantityDelta").asInt()).isEqualTo(-2);
        assertThat(created.path("units").valueStream().map(u -> u.path("barcode").asString() + " "
                + u.path("fromStatus").asString() + " " + u.path("toStatus").asString()))
                .containsExactly("IU0000000001 AVAILABLE LOST", "IU0000000002 AVAILABLE LOST");
        UUID id = UUID.fromString(created.path("adjustmentId").asString());
        for (UUID unit : List.of(first, second)) {
            assertThat(unitRow(unit)).containsEntry("status", "LOST").containsEntry("location_id", null)
                    .containsEntry("warehouse_id", warehouseA).containsEntry("updated_by", manager);
            assertThat(jdbc.sql("SELECT * FROM inventory_unit_history WHERE unit_id = ?").param(unit).query()
                    .singleRow())
                    .containsEntry("from_status", "AVAILABLE").containsEntry("to_status", "LOST")
                    .containsEntry("cause", "ADJUSTMENT").containsEntry("cause_id", id)
                    .containsEntry("location_id", null).containsEntry("created_by", manager);
        }
        assertThat(counters(item)).isEqualTo("1:0:1");
        assertThat(totals(phone)).isEqualTo("1:0:1");
        JsonNode data = event(phone).path("data");
        assertThat(data.path("units").size()).isEqualTo(2);
        assertThat(data.path("units").get(0).propertyNames()).containsExactlyInAnyOrder("unitId", "barcode");
        // lost once
        problem(send(units(phone, location, "LOST", "IU0000000001")), 422, "UNKNOWN_UNIT_BARCODE");
    }

    /** Criterion 4, E7, E8: only an available unit of this product at this location may be lost. */
    @Test
    void onlyAvailableUnitsOfTheLocationAreLost() throws Exception {
        UUID phone = serialized();
        UUID other = serialized();
        UUID elsewhere = location(warehouseA, "A-02");
        UUID item = stock(phone, warehouseA, location, 2, 1, "SERIALIZED");
        unitAt(phone, warehouseA, location, "IU0000000011", "AVAILABLE", "2026-01-01T00:00:00Z");
        reservedUnit(phone, "IU0000000012");
        unitAt(phone, warehouseA, elsewhere, "IU0000000013", "AVAILABLE", "2026-01-01T00:00:00Z");
        unitAt(phone, warehouseA, null, "IU0000000014", "PICKED", "2026-01-01T00:00:00Z");
        unitAt(other, warehouseA, location, "IU0000000015", "AVAILABLE", "2026-01-01T00:00:00Z");

        problem(send(units(phone, location, "LOST", "IU0000000012")), 422, "RESERVED_STOCK_PROTECTED");
        problem(send(units(phone, location, "LOST", "IU0000000011", "IU0000000012")), 422,
                "RESERVED_STOCK_PROTECTED");
        for (String barcode : List.of("IU0000000013", "IU0000000014", "IU0000000015", "IU9999999999")) {
            JsonNode problem = problem(send(units(phone, location, "LOST", "IU0000000011", barcode)), 422,
                    "UNKNOWN_UNIT_BARCODE");
            assertThat(problem.path("errors").get(0).path("field").asString()).isEqualTo("unitBarcodes[1]");
        }
        assertThat(counters(item)).isEqualTo("2:1:1");
        assertNothingAdjusted(phone);
    }

    /** Criteria 5 and 8, PO-7, A1: a lost unit comes back in its warehouse, and can be lost again. */
    @Test
    void aFoundUnitIsAvailableAgainInItsWarehouse() throws Exception {
        UUID phone = serialized();
        UUID unit = unitAt(phone, warehouseA, null, "IU0000000021", "LOST", "2026-01-01T00:00:00Z");
        unitAt(phone, warehouseA, location, "IU0000000022", "AVAILABLE", "2026-01-01T00:00:00Z");
        stock(phone, warehouseA, location, 1, 0, "SERIALIZED");
        UUID shelf = location(warehouseA, "A-03");
        UUID inB = location(warehouseB, "B-01");
        String both = token("WAREHOUSE_MANAGER", warehouseA, warehouseB);

        problem(send(both, key(), units(phone, inB, "FOUND", "IU0000000021")), 422, "UNIT_WAREHOUSE_MISMATCH");
        problem(send(units(phone, shelf, "FOUND", "IU0000000022")), 422, "UNKNOWN_UNIT_BARCODE");
        problem(send(units(phone, shelf, "FOUND", "IU0000000099")), 422, "UNKNOWN_UNIT_BARCODE");
        assertNothingAdjusted(phone);

        created(send(units(phone, shelf, "FOUND", "IU0000000021")));

        assertThat(unitRow(unit)).containsEntry("status", "AVAILABLE").containsEntry("location_id", shelf);
        assertThat(totals(phone)).isEqualTo("2:0:2");
        assertThat(jdbc.sql("SELECT * FROM stock_item WHERE location_id = ?").param(shelf).query().singleRow())
                .containsEntry("tracking_mode", "SERIALIZED").containsEntry("on_hand", 1)
                .containsEntry("created_by", manager);
        created(send(units(phone, shelf, "LOST", "IU0000000021")));
        assertThat(totals(phone)).isEqualTo("1:0:1");
    }

    /** Criterion 6, E4: nothing tells why a location cannot be used. */
    @Test
    void onlyAnActiveStorageLocationInScopeIsAdjusted() throws Exception {
        UUID quarantine = location(warehouseA, "Q-01");
        jdbc.sql("UPDATE location_summary SET type = 'QUARANTINE' WHERE location_id = ?").param(quarantine).update();
        UUID inactive = location(warehouseA, "A-04");
        jdbc.sql("UPDATE location_summary SET active = false WHERE location_id = ?").param(inactive).update();
        UUID foreign = location(warehouseB, "B-01");
        stock(product, warehouseA, inactive, 5, 0);

        for (UUID bad : List.of(quarantine, inactive, foreign, UUID.randomUUID())) {
            problem(send(body(product, bad, "FOUND", "\"quantityDelta\":1,\"note\":\"n\"")), 422, "INVALID_LOCATION");
        }
        problem(send(token("WAREHOUSE_MANAGER"), key(), quantity("FOUND", 1)), 422, "INVALID_LOCATION");
        assertNothingAdjusted(product);
    }

    /** OD-4 (issue #148): an inactive product still has stock. No rule stops an inactive warehouse either. */
    @Test
    void stockOfAnInactiveProductOrWarehouseCanBeAdjusted() throws Exception {
        UUID old = product(seller, "OLD", "Old mug", "QUANTITY", false);
        jdbc.sql("""
                        INSERT INTO warehouse_summary (warehouse_id, code, name, country, active, source_version)
                        VALUES (?, ?, 'Old hall', 'DE', false, 2)""")
                .params(warehouseA, "W-" + warehouseA.toString().substring(24)).update();

        created(send(body(old, location, "FOUND", "\"quantityDelta\":1,\"note\":\"n\"")));
    }

    /** Criterion 7, E3, E9, E12 and the validations table. */
    @Test
    void invalidRequestsAreRejected() throws Exception {
        UUID phone = serialized();
        stock(product, warehouseA, location, 5, 0);
        List<String> wrongForQuantity = List.of(
                "\"quantityDelta\":-1", // no note
                "\"quantityDelta\":-1,\"note\":\"  \"",
                "\"quantityDelta\":-1,\"note\":\"" + "n".repeat(1001) + "\"",
                "\"quantityDelta\":-1,\"note\":\"a\\u0000\"",
                "\"quantityDelta\":-1,\"note\":\"n\",\"sellerNote\":\"" + "s".repeat(501) + "\"",
                "\"quantityDelta\":0,\"note\":\"n\"",
                "\"quantityDelta\":100001,\"note\":\"n\"",
                "\"quantityDelta\":-100001,\"note\":\"n\"",
                "\"note\":\"n\"",
                "\"quantityDelta\":-1,\"note\":\"n\",\"unitBarcodes\":[\"IU1\"]");
        for (String fields : wrongForQuantity) {
            problem(send(body(product, location, "COUNT_CORRECTION", fields)), 422, "VALIDATION_FAILED");
        }
        problem(send(quantity("LOST", 1)), 422, "VALIDATION_FAILED");
        problem(send(quantity("FOUND", -1)), 422, "VALIDATION_FAILED");
        for (String fields : List.of("\"note\":\"n\"", "\"note\":\"n\",\"unitBarcodes\":[]",
                "\"note\":\"n\",\"unitBarcodes\":[\" \"]", "\"note\":\"n\",\"unitBarcodes\":[null]",
                "\"note\":\"n\",\"unitBarcodes\":[\"IU1\",\" IU1 \"]",
                "\"note\":\"n\",\"unitBarcodes\":[\"IU1\"],\"quantityDelta\":-1",
                "\"unitBarcodes\":[\"IU1\"]")) {
            problem(send(body(phone, location, "LOST", fields)), 422, "VALIDATION_FAILED");
        }
        for (String reason : List.of("BROKEN", "DAMAGED")) {
            problem(send(quantity(reason, -1)), 422, "VALIDATION_FAILED");
        }
        problem(send("{\"reasonCode\":\"LOST\",\"note\":\"n\"}"), 422, "VALIDATION_FAILED");
        problem(send("{"), 400, "MALFORMED_REQUEST");
        problem(send(body(product, location, "LOST", "\"quantityDelta\":\"-1\",\"note\":\"n\"")), 400,
                "MALFORMED_REQUEST");
        problem(send(body(UUID.randomUUID(), location, "LOST", "\"quantityDelta\":-1,\"note\":\"n\"")), 404,
                "RESOURCE_NOT_FOUND");
        assertNothingAdjusted(product);
        assertNothingAdjusted(phone);
    }

    /** The limit of issue #148: 2 000 units in one request, whose event stays below Kafka's default record size. */
    @Test
    void aSerializedAdjustmentTakesAtMostTwoThousandUnits() throws Exception {
        UUID phone = serialized();
        stock(phone, warehouseA, location, 2001, 0, "SERIALIZED");
        // with the longest manufacturer serial, the largest unit an event can carry in ASCII
        jdbc.sql("""
                        INSERT INTO inventory_unit (id, barcode, manufacturer_serial, seller_id, product_id,
                                                    warehouse_id, location_id, status, source_shipment_id)
                        SELECT gen_random_uuid(), 'IU' || lpad((7000000000 + n)::text, 10, '0'), repeat('S', 128), ?, ?,
                               ?, ?, 'AVAILABLE', gen_random_uuid()
                        FROM generate_series(1, 2001) n""")
                .params(seller, phone, warehouseA, location).update();
        String[] barcodes = java.util.stream.IntStream.rangeClosed(1, 2001)
                .mapToObj(n -> "IU" + (7_000_000_000L + n)).toArray(String[]::new);

        JsonNode problem = problem(send(units(phone, location, "LOST", barcodes)), 422, "VALIDATION_FAILED");
        assertThat(problem.path("errors").get(0).path("field").asString()).isEqualTo("unitBarcodes");
        assertNothingAdjusted(phone);

        created(send(units(phone, location, "LOST", Arrays.copyOf(barcodes, 2000))));

        assertThat(totals(phone)).isEqualTo("1:0:1");
        assertThat(event(phone).path("data").path("units").size()).isEqualTo(2000);
        assertThat(jdbc.sql("SELECT octet_length(payload::text) FROM outbox_event WHERE subject = ? AND topic = ?")
                .params(phone.toString(), TOPIC).query(Integer.class).single()).isLessThan(1_000_000);
    }

    /** A3, E10: a replay answers as before and changes nothing; a failed request leaves its key free. */
    @Test
    void theIdempotencyKeyAdjustsOnce() throws Exception {
        stock(product, warehouseA, location, 5, 0);
        String worker = token("WAREHOUSE_MANAGER", warehouseA);
        String key = key();
        problem(send(worker, key, quantity("LOST", -9)), 422, "NEGATIVE_STOCK_NOT_ALLOWED");

        var first = send(worker, key, quantity("LOST", -2));
        var replay = send(worker, key, quantity("LOST", -2));

        assertThat(replay.getStatus()).isEqualTo(201);
        assertThat(replay.getHeader("Location")).isEqualTo(first.getHeader("Location"));
        assertThat(json.readTree(replay.getContentAsString())).isEqualTo(created(first));
        assertThat(totals(product)).isEqualTo("3:0:3");
        assertThat(events(product, TOPIC)).hasSize(1);
        problem(send(worker, key, quantity("LOST", -1)), 422, "IDEMPOTENCY_KEY_REUSED");

        JsonNode missing = problem(send(worker, null, quantity("LOST", -1)), 400, "VALIDATION_FAILED");
        assertThat(missing.path("errors").get(0).path("field").asString()).isEqualTo("Idempotency-Key");
        problem(send(worker, "abc", quantity("LOST", -1)), 400, "VALIDATION_FAILED");
    }

    /** E1, E2 and UC-INVENTORY-010 E1, E2. */
    @Test
    void onlyManagersAdjustAndReadAsStaff() throws Exception {
        String body = quantity("FOUND", 1);
        problem(send(null, key(), body), 401, "UNAUTHENTICATED");
        problem(send("Bearer not-a-token", key(), body), 401, "UNAUTHENTICATED");
        for (String token : List.of(sellerToken(), admin(), token("WAREHOUSE_WORKER", warehouseA))) {
            problem(send(token, key(), body), 403, "ACCESS_DENIED");
        }
        assertNothingAdjusted(product);
        for (String uri : List.of(ADJUSTMENTS, ADJUSTMENTS + "/" + UUID.randomUUID())) {
            problem(mvc.perform(get(uri)).andReturn().getResponse(), 401, "UNAUTHENTICATED");
            problem(fetch(sellerToken(), uri), 403, "ACCESS_DENIED");
            problem(fetch(token("WAREHOUSE_WORKER", warehouseA), uri), 403, "ACCESS_DENIED");
        }
    }

    /** Criterion 9, BR-6, PO-1: the staff note reaches staff only. */
    @Test
    void theNoteIsForStaffOnly(CapturedOutput output) throws Exception {
        UUID phone = serialized();
        UUID unit = unitAt(phone, warehouseA, location, "IU0000000031", "AVAILABLE", "2026-01-01T00:00:00Z");
        stock(phone, warehouseA, location, 1, 0, "SERIALIZED");

        JsonNode created = created(send(body(phone, location, "LOST",
                "\"unitBarcodes\":[\"IU0000000031\"],\"note\":\"Ziegenbart dropped it\",\"sellerNote\":\"Missing\"")));
        String id = created.path("adjustmentId").asString();

        assertThat(body(token("WAREHOUSE_MANAGER", warehouseA), ADJUSTMENTS + "/" + id).path("note").asString())
                .isEqualTo("Ziegenbart dropped it");
        assertThat(events(phone, TOPIC).toString()).contains("Missing").doesNotContain("Ziegenbart");
        assertThat(events(UUID.fromString(id), "audit.events").toString()).doesNotContain("Ziegenbart", "Missing");
        assertThat(body(sellerToken(), HISTORY, phone).toString()).doesNotContain("Ziegenbart", "Missing",
                manager.toString(), warehouseA.toString(), location.toString(), "A-01");
        assertThat(body(sellerToken(), "/api/v1/inventory-units/{id}", unit).toString())
                .doesNotContain("Ziegenbart", manager.toString(), warehouseA.toString());
        assertThat(output.getAll()).doesNotContain("Ziegenbart");
    }

    /** Criterion 10, BR-7: the alert follows the adjustment in the same transaction. */
    @Test
    void anAdjustmentThatCrossesTheThresholdRaisesAnAlert() throws Exception {
        stock(product, warehouseA, location, 6, 0);
        threshold(product, seller, 5, "OK");

        created(send(quantity("LOST", -2)));
        created(send(quantity("FOUND", 1)));

        assertThat(events(product, TOPIC).stream().map(e -> e.path("type").asString())).containsExactly(
                "inventory.StockAdjusted.v1", "inventory.LowStockDetected.v1", "inventory.StockAdjusted.v1",
                "inventory.LowStockResolved.v1");
        assertThat(events(product, TOPIC).get(1).path("data").path("totalAvailable").asInt()).isEqualTo(4);
    }

    /** Criterion 10: without the audit entry nothing is kept, and the key is free for the retry. */
    @Test
    void aFailureLeavesNothingBehind() throws Exception {
        UUID phone = serialized();
        UUID unit = unitAt(phone, warehouseA, location, "IU0000000041", "AVAILABLE", "2026-01-01T00:00:00Z");
        UUID item = stock(phone, warehouseA, location, 1, 0, "SERIALIZED");
        threshold(phone, seller, 1, "OK");
        String token = token("WAREHOUSE_MANAGER", warehouseA);
        String key = key();
        String body = units(phone, location, "LOST", "IU0000000041");
        executeAsOwner("""
                CREATE FUNCTION fail_adjustment() RETURNS trigger LANGUAGE plpgsql AS
                'BEGIN RAISE EXCEPTION ''injected''; END';
                CREATE TRIGGER fail_adjustment BEFORE INSERT ON outbox_event FOR EACH ROW
                WHEN (NEW.topic = 'audit.events' AND NEW.payload->'data'->>'sellerId' = '%s')
                EXECUTE FUNCTION fail_adjustment()""".formatted(seller));
        try {
            assertThat(send(token, key, body).getStatus()).isEqualTo(500);
        } finally {
            executeAsOwner("DROP TRIGGER fail_adjustment ON outbox_event; DROP FUNCTION fail_adjustment()");
        }
        assertThat(counters(item)).isEqualTo("1:0:1");
        assertThat(totals(phone)).isEqualTo("1:0:1");
        assertThat(unitRow(unit)).containsEntry("status", "AVAILABLE");
        assertNothingAdjusted(phone);

        created(send(token, key, body));
    }

    /** Two managers at the same moment, both held at the product's row lock: the stock is taken once. */
    @Test
    void simultaneousAdjustmentsSeeEachOther() throws Exception {
        UUID item = stock(product, warehouseA, location, 5, 2);

        var responses = atTheSameMoment(product, quantity("LOST", -2));

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(201, 422);
        problem(responses.stream().filter(r -> r.getStatus() == 422).findFirst().orElseThrow(), 422,
                "RESERVED_STOCK_PROTECTED");
        assertThat(counters(item)).isEqualTo("3:2:1");
        assertThat(events(product, TOPIC)).hasSize(1);
    }

    /** A unit is found once, also by two requests at the same moment. */
    @Test
    void aUnitIsFoundOnce() throws Exception {
        UUID phone = serialized();
        unitAt(phone, warehouseA, null, "IU0000000051", "LOST", "2026-01-01T00:00:00Z");
        jdbc.sql("INSERT INTO product_stock (product_id, seller_id) VALUES (?, ?)").params(phone, seller).update();

        var responses = atTheSameMoment(phone, units(phone, location, "FOUND", "IU0000000051"));

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(201, 422);
        assertThat(totals(phone)).isEqualTo("1:0:1");
        assertThat(events(phone, TOPIC)).hasSize(1);
    }

    /** UC-INVENTORY-010 criteria 1 and 3: scope, filters, sort and fields of the list. */
    @Test
    void managersListTheAdjustmentsOfTheirWarehouses() throws Exception {
        UUID inB = location(warehouseB, "B-01");
        UUID cup = product("CUP");
        String both = token("WAREHOUSE_MANAGER", warehouseA, warehouseB);
        String found = id(send(both, key(), quantity("FOUND", 3)));
        String lost = id(send(both, key(), quantity("LOST", -1)));
        String other = id(send(both, key(), body(cup, inB, "FOUND", "\"quantityDelta\":1,\"note\":\"n\"")));
        createdAt(found, "2026-01-01T00:00:00Z");
        createdAt(lost, "2026-02-01T00:00:00Z");
        createdAt(other, "2026-03-01T00:00:00Z");
        String own = token("WAREHOUSE_MANAGER", warehouseA);
        String mine = ADJUSTMENTS + "?sellerId=" + seller;

        assertThat(values(body(own, mine), "adjustmentId")).containsExactly(lost, found);
        assertThat(values(body(both, mine), "adjustmentId")).containsExactly(other, lost, found);
        assertThat(values(body(admin(), mine + "&sort=createdAt,asc"), "adjustmentId"))
                .containsExactly(found, lost, other);
        assertThat(values(body(own, ADJUSTMENTS + "?warehouseId=" + warehouseB), "adjustmentId")).isEmpty();
        assertThat(values(body(token("WAREHOUSE_MANAGER"), mine), "adjustmentId")).isEmpty();
        assertThat(values(body(own, mine + "&reason=LOST"), "adjustmentId")).containsExactly(lost);
        assertThat(values(body(both, ADJUSTMENTS + "?productId=" + cup), "adjustmentId")).containsExactly(other);
        assertThat(values(body(both, mine + "&createdFrom=2026-02-01T00:00:00Z&createdTo=2026-03-01T00:00:00Z"),
                "adjustmentId")).containsExactly(lost);
        assertThat(values(body(both, mine + "&size=1&page=1"), "adjustmentId")).containsExactly(lost);
        assertThat(body(own, mine).path("content").get(0).propertyNames()).containsExactlyInAnyOrder("adjustmentId",
                "productId", "sku", "sellerId", "warehouseId", "locationId", "locationCode", "quantityDelta",
                "reasonCode", "adjustedByUserId", "adjustedAt");

        problem(fetch(own, ADJUSTMENTS + "/" + other), 404, "RESOURCE_NOT_FOUND");
        problem(fetch(own, ADJUSTMENTS + "/" + UUID.randomUUID()), 404, "RESOURCE_NOT_FOUND");
        assertThat(body(admin(), ADJUSTMENTS + "/" + other).path("sku").asString()).isEqualTo("CUP");
        for (String query : List.of("?reason=BROKEN", "?createdFrom=yesterday", "?sort=sku", "?size=101",
                "?warehouseId=x", "?createdTo=%2B1000000000-01-01T00:00:00Z")) {
            problem(fetch(own, ADJUSTMENTS + query), 400, "VALIDATION_FAILED");
        }
        problem(fetch(own, ADJUSTMENTS + "/abc"), 400, "VALIDATION_FAILED");
    }

    /** UC-INVENTORY-010 criterion 2: the read side of a damaged adjustment, which no code writes yet. */
    @Test
    void theDetailOfADamagedAdjustmentNamesItsLot() throws Exception {
        UUID id = UUID.randomUUID();
        UUID lot = UUID.randomUUID();
        UUID photo = UUID.randomUUID();
        executeAsOwner("""
                BEGIN;
                INSERT INTO quarantine_lot (id, lot_number, seller_id, product_id, sku, tracking_mode, warehouse_id,
                    location_id, quantity, source_type, source_adjustment_id)
                VALUES ('%1$s', 'QL-' || lpad(nextval('quarantine_lot_number_seq')::text, 8, '0'), '%2$s', '%3$s',
                    'MUG', 'QUANTITY', '%4$s', gen_random_uuid(), 2, 'ADJUSTMENT', '%5$s');
                INSERT INTO quarantine_lot_attachment (lot_id, attachment_id, seller_id, position)
                VALUES ('%1$s', '%6$s', '%2$s', 0);
                INSERT INTO product_stock (product_id, seller_id) VALUES ('%3$s', '%2$s');
                INSERT INTO stock_item (id, seller_id, product_id, tracking_mode, warehouse_id, location_id)
                VALUES ('%5$s', '%2$s', '%3$s', 'QUANTITY', '%4$s', '%7$s');
                INSERT INTO stock_adjustment (id, seller_id, product_id, sku, tracking_mode, warehouse_id,
                    location_id, stock_item_id, quantity_delta, reason_code, damage_reason_code, note,
                    quarantine_lot_id, quarantine_location_id, adjusted_at, created_by)
                VALUES ('%5$s', '%2$s', '%3$s', 'MUG', 'QUANTITY', '%4$s', '%7$s', '%5$s', -2, 'DAMAGED',
                    'DEFECTIVE', 'n', '%1$s', '%7$s', now(), gen_random_uuid());
                COMMIT""".formatted(lot, seller, product, warehouseA, id, photo, location));

        JsonNode detail = body(token("WAREHOUSE_MANAGER", warehouseA), ADJUSTMENTS + "/" + id);

        assertThat(detail.path("damageReasonCode").asString()).isEqualTo("DEFECTIVE");
        assertThat(detail.path("quarantineLotId").asString()).isEqualTo(lot.toString());
        assertThat(detail.path("quarantineLocationId").asString()).isEqualTo(location.toString());
        assertThat(detail.path("attachmentIds").valueStream().map(JsonNode::asString))
                .containsExactly(photo.toString());
        assertThat(body(sellerToken(), HISTORY, product).path("content").get(0).path("damageReasonCode").asString())
                .isEqualTo("DEFECTIVE");
    }

    /** UC-INVENTORY-001 criteria 7 to 9: the seller's history, newest first, delta, reason and time only. */
    @Test
    void aSellerSeesCorrectionsAsChangesOfTheTotal() throws Exception {
        String first = id(send(quantity("FOUND", 3)));
        String second = id(send(quantity("LOST", -1)));
        createdAt(first, "2026-01-01T00:00:00Z");

        JsonNode page = body(sellerToken(), HISTORY, product);

        assertThat(values(page, "adjustmentId")).containsExactly(second, first);
        assertThat(page.path("page").path("totalElements").asInt()).isEqualTo(2);
        assertThat(page.path("content").get(0).propertyNames())
                .containsExactlyInAnyOrder("adjustmentId", "quantityDelta", "reasonCode", "adjustedAt");
        assertThat(page.path("content").get(0).path("quantityDelta").asInt()).isEqualTo(-1);
        assertThat(values(body(sellerToken(), HISTORY + "?size=1&page=1", product), "adjustmentId"))
                .containsExactly(first);
        assertThat(values(body(admin(), HISTORY, product), "adjustmentId")).containsExactly(second, first);
        assertThat(values(body(sellerToken(), HISTORY, product("EMPTY")), "adjustmentId")).isEmpty();

        String stranger = token(List.of("SELLER"), UUID.randomUUID());
        problem(fetch(stranger, HISTORY.replace("{id}", product.toString())), 404, "RESOURCE_NOT_FOUND");
        problem(fetch(sellerToken(), HISTORY.replace("{id}", UUID.randomUUID().toString())), 404,
                "RESOURCE_NOT_FOUND");
        problem(fetch(token("WAREHOUSE_MANAGER", warehouseA), HISTORY.replace("{id}", product.toString())), 403,
                "ACCESS_DENIED");
        problem(mvc.perform(get(HISTORY, product)).andReturn().getResponse(), 401, "UNAUTHENTICATED");
        problem(fetch(sellerToken(), HISTORY.replace("{id}", "abc")), 400, "VALIDATION_FAILED");
        problem(fetch(sellerToken(), HISTORY.replace("{id}", product.toString()) + "?size=0"), 400,
                "VALIDATION_FAILED");
    }

    private List<MockHttpServletResponse> atTheSameMoment(UUID lockedProduct, String body) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<MockHttpServletResponse>> calls = new ArrayList<>();
            try (Connection holder = dataSource.getConnection()) {
                holder.setAutoCommit(false);
                try (PreparedStatement statement = holder.prepareStatement(
                        "SELECT 1 FROM product_stock WHERE product_id = ? FOR UPDATE")) {
                    statement.setObject(1, lockedProduct);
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
            return List.of(calls.get(0).get(), calls.get(1).get());
        }
    }

    private UUID serialized() {
        return product(seller, "PHONE-" + UUID.randomUUID(), "Phone", "SERIALIZED", true);
    }

    private UUID stock(UUID productId, UUID warehouseId, UUID locationId, int onHand, int reserved) {
        return stock(productId, warehouseId, locationId, onHand, reserved, "QUANTITY");
    }

    /** A stock item whose counters are part of the product totals. */
    private UUID stock(UUID productId, UUID warehouseId, UUID locationId, int onHand, int reserved, String mode) {
        jdbc.sql("INSERT INTO product_stock (product_id, seller_id) VALUES (?, ?) ON CONFLICT DO NOTHING")
                .params(productId, seller).update();
        jdbc.sql("UPDATE product_stock SET on_hand = on_hand + ?, reserved = reserved + ? WHERE product_id = ?")
                .params(onHand, reserved, productId).update();
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO stock_item (id, seller_id, product_id, tracking_mode, warehouse_id, location_id,
                                                on_hand, reserved)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, seller, productId, mode, warehouseId, locationId, onHand, reserved).update();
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

    private void createdAt(String adjustmentId, String at) {
        executeAsOwner("UPDATE stock_adjustment SET created_at = '" + at + "' WHERE id = '" + adjustmentId + "'");
    }

    private Map<String, Object> unitRow(UUID unit) {
        return jdbc.sql("SELECT * FROM inventory_unit WHERE id = ?").param(unit).query().singleRow();
    }

    private String counters(UUID item) {
        return jdbc.sql("SELECT on_hand || ':' || reserved || ':' || available FROM stock_item WHERE id = ?")
                .param(item).query(String.class).single();
    }

    private String totals(UUID productId) {
        return jdbc.sql("""
                        SELECT on_hand || ':' || reserved || ':' || available FROM product_stock WHERE product_id = ?""")
                .param(productId).query(String.class).single();
    }

    private void assertNothingAdjusted(UUID productId) {
        assertThat(jdbc.sql("SELECT count(*) FROM stock_adjustment WHERE product_id = ?").param(productId)
                .query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM stock_movement WHERE product_id = ?").param(productId)
                .query(Long.class).single()).isZero();
        assertThat(events(productId, TOPIC)).isEmpty();
    }

    private String quantity(String reason, int delta) {
        return body(product, location, reason, "\"quantityDelta\":" + delta + ",\"note\":\"n\"");
    }

    private static String units(UUID productId, UUID locationId, String reason, String... barcodes) {
        String list = Arrays.stream(barcodes).map(b -> "\"" + b + "\"").collect(Collectors.joining(","));
        return body(productId, locationId, reason, "\"unitBarcodes\":[" + list + "],\"note\":\"n\"");
    }

    private static String body(UUID productId, UUID locationId, String reason, String fields) {
        return "{\"productId\":\"%s\",\"locationId\":\"%s\",\"reasonCode\":\"%s\",%s}"
                .formatted(productId, locationId, reason, fields);
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private String token(String role, UUID... warehouses) {
        return "Bearer " + TestTokens.token(manager.toString(), List.of(role), null,
                Arrays.stream(warehouses).map(UUID::toString).toList());
    }

    private MockHttpServletResponse send(String body) throws Exception {
        return send(token("WAREHOUSE_MANAGER", warehouseA), key(), body);
    }

    private MockHttpServletResponse send(String authorization, String key, String body) throws Exception {
        var request = post(ADJUSTMENTS).contentType(MediaType.APPLICATION_JSON).content(body);
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private MockHttpServletResponse fetch(String authorization, String uri) throws Exception {
        return mvc.perform(get(java.net.URI.create(uri)).header("Authorization", authorization)).andReturn()
                .getResponse();
    }

    private JsonNode created(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        return json.readTree(response.getContentAsString());
    }

    private String id(MockHttpServletResponse response) throws Exception {
        return created(response).path("adjustmentId").asString();
    }

    private JsonNode problem(MockHttpServletResponse response, int status, String code) throws Exception {
        JsonNode problem = json.readTree(response.getContentAsString());
        assertThat(response.getStatus()).as(problem.toString()).isEqualTo(status);
        assertThat(problem.path("code").asString()).isEqualTo(code);
        return problem;
    }

    private JsonNode event(UUID productId) {
        List<JsonNode> events = events(productId, TOPIC);
        assertThat(events).hasSize(1);
        return events.getFirst();
    }

    private List<JsonNode> events(UUID subject, String topic) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? AND topic = ? ORDER BY seq")
                .params(subject.toString(), topic).query(String.class).list().stream().map(json::readTree).toList();
    }
}
