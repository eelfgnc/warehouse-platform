package com.wfp.inventory.quarantine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.wfp.inventory.support.StaffViewTestBase;
import com.wfp.inventory.support.TestTokens;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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

/** UC-INVENTORY-007: staff record the disposal of a quarantine lot. */
@ExtendWith(OutputCaptureExtension.class)
class QuarantineDisposalIntegrationTest extends StaffViewTestBase {

    private static final String TOPIC = "inventory.quarantine-lot.events";
    private static final String BODY = "{\"version\":1}";

    @Autowired DataSource dataSource;

    private final UUID user = UUID.randomUUID();
    private final UUID shipment = UUID.randomUUID();
    private UUID location;
    private UUID product;

    @BeforeEach
    void aProduct() {
        location = location(warehouseA, "Q-07");
        product = product("PHONE");
        totals(product, seller, 5, 1, 4, "2026-01-01T00:00:00Z");
    }

    /** Criteria 1 and 2: lot, units, totals, ledger, one event and one audit entry. */
    @Test
    void aSerializedLotIsDisposedWithItsUnits() throws Exception {
        UUID lot = lot("SERIALIZED", 3);
        List<UUID> units = List.of(quarantinedUnit(lot), quarantinedUnit(lot), quarantinedUnit(lot));

        var response = record(lot, BODY);

        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        JsonNode body = json.readTree(response.getContentAsString());
        assertThat(body.path("status").asString()).isEqualTo("DISPOSED");
        assertThat(body.path("version").asInt()).isEqualTo(2);
        assertThat(body.path("disposedAt").asString()).isNotBlank();
        assertThat(body.path("disposedByUserId").asString()).isEqualTo(user.toString());
        assertThat(body.path("disposalNote").isMissingNode()).isTrue();
        assertThat(body.path("units").valueStream().map(u -> u.path("status").asString()))
                .containsExactly("DISPOSED", "DISPOSED", "DISPOSED");
        assertThat(row(lot)).containsEntry("status", "DISPOSED").containsEntry("disposed_by", user)
                .containsEntry("updated_by", user).containsEntry("disposal_note", null);
        for (UUID unit : units) {
            assertThat(jdbc.sql("SELECT * FROM inventory_unit WHERE id = ?").param(unit).query().singleRow())
                    .containsEntry("status", "DISPOSED").containsEntry("location_id", null)
                    .containsEntry("quarantine_lot_id", lot).containsEntry("updated_by", user);
            assertThat(jdbc.sql("SELECT * FROM inventory_unit_history WHERE unit_id = ?").param(unit).query()
                    .singleRow())
                    .containsEntry("from_status", "QUARANTINED").containsEntry("to_status", "DISPOSED")
                    .containsEntry("cause", "DISPOSAL").containsEntry("cause_id", lot)
                    .containsEntry("warehouse_id", warehouseA).containsEntry("location_id", null)
                    .containsEntry("created_by", user);
        }
        // BR-3: only the quarantined total falls
        assertThat(totals()).isEqualTo("5:1:1");
        assertThat(jdbc.sql("SELECT * FROM stock_movement WHERE quarantine_lot_id = ?").param(lot).query()
                .singleRow())
                .containsEntry("movement_type", "QUARANTINE_DISPOSED").containsEntry("quarantined_delta", -3)
                .containsEntry("on_hand_delta", 0).containsEntry("reserved_delta", 0)
                .containsEntry("source_type", "QUARANTINE_LOT").containsEntry("source_id", lot)
                .containsEntry("location_id", location).containsEntry("stock_item_id", null)
                .containsEntry("created_by", user);

        assertThat(events(lot, TOPIC)).hasSize(1);
        JsonNode envelope = events(lot, TOPIC).getFirst();
        assertThat(envelope.path("type").asString()).isEqualTo("inventory.QuarantineLotDisposed.v1");
        assertThat(envelope.path("subject").asString()).isEqualTo(lot.toString());
        assertThat(envelope.path("sellerid").asString()).isEqualTo(seller.toString());
        JsonNode data = envelope.path("data");
        // warehouse-service completes its task and activity-service notifies from these
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("lotId", "lotNumber", "sellerId", "warehouseId",
                "locationId", "locationCode", "productId", "sku", "trackingMode", "quantity", "units", "sourceType",
                "sourceShipmentId", "sourceShipmentNumber", "disposedByUserId", "disposedAt");
        assertThat(data.path("lotId").asString()).isEqualTo(lot.toString());
        assertThat(data.path("lotNumber").asString()).isEqualTo(row(lot).get("lot_number"));
        assertThat(data.path("sellerId").asString()).isEqualTo(seller.toString());
        assertThat(data.path("warehouseId").asString()).isEqualTo(warehouseA.toString());
        assertThat(data.path("locationCode").asString()).isEqualTo("Q-07");
        assertThat(data.path("quantity").asInt()).isEqualTo(3);
        assertThat(data.path("units").size()).isEqualTo(3);
        assertThat(data.path("units").get(0).propertyNames())
                .containsExactlyInAnyOrder("unitId", "barcode", "reasonCode");
        assertThat(data.path("disposedByUserId").asString()).isEqualTo(user.toString());
        assertThat(data.path("disposedAt").asString()).matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}Z");

        assertThat(events(lot, "audit.events")).hasSize(1);
        JsonNode audit = events(lot, "audit.events").getFirst().path("data");
        assertThat(audit.path("action").asString()).isEqualTo("QUARANTINE_DISPOSED");
        assertThat(audit.path("actorId").asString()).isEqualTo(user.toString());
        assertThat(audit.path("sellerId").asString()).isEqualTo(seller.toString());
        assertThat(audit.path("warehouseId").asString()).isEqualTo(warehouseA.toString());
        assertThat(audit.path("resourceType").asString()).isEqualTo("QUARANTINE_LOT");
        assertThat(audit.path("details").propertyNames()).containsExactlyInAnyOrder("lotNumber", "sku", "quantity");
        assertThat(audit.path("details").path("quantity").asInt()).isEqualTo(3);
    }

    /** A1: a QUANTITY lot has no units; a manager may record it too. */
    @Test
    void aQuantityLotChangesTheLotAndTheTotalsOnly() throws Exception {
        UUID lot = lot("QUANTITY", 3);

        var response = send(token("WAREHOUSE_MANAGER", warehouseA), lot, UUID.randomUUID().toString(), BODY);

        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        assertThat(totals()).isEqualTo("5:1:1");
        assertThat(events(lot, TOPIC).getFirst().path("data").path("units").size()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM inventory_unit_history WHERE cause_id = ?").param(lot)
                .query(Long.class).single()).isZero();
    }

    /** Criterion 5, A3, BR-5: the note is in the staff view and nowhere the seller can reach. */
    @Test
    void theNoteIsForStaffOnly(CapturedOutput output) throws Exception {
        UUID lot = lot("SERIALIZED", 1);
        UUID unit = quarantinedUnit(lot);

        var response = record(lot, "{\"version\":1,\"note\":\"Shredded by Ziegenbart\"}");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(json.readTree(response.getContentAsString()).path("disposalNote").asString())
                .isEqualTo("Shredded by Ziegenbart");
        assertThat(body(staff("WAREHOUSE_WORKER", warehouseA), "/api/v1/ops/quarantine-lots/{id}", lot)
                .path("disposalNote").asString()).isEqualTo("Shredded by Ziegenbart");

        JsonNode sellerLot = body(sellerToken(), "/api/v1/quarantine-lots/{id}", lot);
        assertThat(sellerLot.path("status").asString()).isEqualTo("DISPOSED");
        assertThat(sellerLot.path("disposedAt").asString()).isNotBlank();
        assertThat(sellerLot.toString()).doesNotContain("Ziegenbart", user.toString());
        assertThat(body(sellerToken(), "/api/v1/quarantine-lots").toString()).doesNotContain("Ziegenbart");
        JsonNode sellerUnit = body(sellerToken(), "/api/v1/inventory-units/{id}", unit);
        assertThat(sellerUnit.path("status").asString()).isEqualTo("DISPOSED");
        assertThat(sellerUnit.path("history").valueStream().map(h -> h.path("cause").asString()))
                .containsExactly("DISPOSAL");
        assertThat(sellerUnit.toString()).doesNotContain("Ziegenbart", user.toString(), warehouseA.toString());
        JsonNode staffUnit = body(staff("WAREHOUSE_WORKER", warehouseA), "/api/v1/ops/inventory-units/{id}", unit);
        assertThat(staffUnit.path("history").get(0).path("actorUserId").asString()).isEqualTo(user.toString());

        assertThat(events(lot, TOPIC).getFirst().toString()).doesNotContain("Ziegenbart");
        assertThat(events(lot, "audit.events").getFirst().toString()).doesNotContain("Ziegenbart");
        assertThat(output.getAll()).doesNotContain("Ziegenbart");
    }

    /** E7 and the validations table. */
    @Test
    void invalidBodiesAreRejected() throws Exception {
        UUID lot = lot("QUANTITY", 2);
        for (String body : List.of("{}", "{\"note\":\"x\"}", "{\"version\":1,\"note\":\"" + "n".repeat(501) + "\"}",
                "{\"version\":1,\"note\":\"a\\u0000b\"}")) {
            problem(record(lot, body), 422, "VALIDATION_FAILED");
        }
        problem(record(lot, "{"), 400, "MALFORMED_REQUEST");
        problem(record(lot, "{\"version\":\"one\"}"), 400, "MALFORMED_REQUEST");
        assertNotDisposed(lot);

        assertThat(record(lot, "{\"version\":1,\"note\":\"" + "n".repeat(500) + "\"}").getStatus()).isEqualTo(200);
    }

    /** Criterion 3, E4, E5: the status is checked before the version. */
    @Test
    void onlyALotAwaitingDisposalAtItsCurrentVersionIsDisposed() throws Exception {
        UUID undecided = lot("QUANTITY", 1);
        jdbc.sql("""
                        UPDATE quarantine_lot SET status = 'AWAITING_DECISION', decision = NULL, decided_at = NULL,
                            decided_by = NULL WHERE id = ?""").param(undecided).update();
        UUID returning = lot("QUANTITY", 1);
        jdbc.sql("""
                        UPDATE quarantine_lot SET status = 'RETURN_REQUESTED', decision = 'RETURN_TO_SELLER',
                            return_recipient_name = 'n', return_recipient_phone = '+4930998877',
                            return_recipient_email = 'n@example.org', return_address_line1 = 'l',
                            return_address_city = 'c', return_address_postal_code = 'p', return_address_country = 'DE'
                        WHERE id = ?""").param(returning).update();
        for (UUID lot : List.of(undecided, returning)) {
            problem(record(lot, BODY), 409, "LOT_NOT_AWAITING_DISPOSAL");
            assertThat(events(lot, TOPIC)).isEmpty();
            assertThat(events(lot, "audit.events")).isEmpty();
        }
        UUID lot = lot("QUANTITY", 2);
        problem(record(lot, "{\"version\":0}"), 409, "CONCURRENT_MODIFICATION");
        assertNotDisposed(lot);
        assertThat(record(lot, BODY).getStatus()).isEqualTo(200);
        // BR-2: once, also with a new key and the current version
        problem(record(lot, "{\"version\":2}"), 409, "LOT_NOT_AWAITING_DISPOSAL");
        problem(record(lot, "{\"version\":9}"), 409, "LOT_NOT_AWAITING_DISPOSAL");
        assertThat(events(lot, TOPIC)).hasSize(1);
        assertThat(totals()).isEqualTo("5:1:2");
    }

    /** A2, E6. */
    @Test
    void theIdempotencyKeyDisposesOnce() throws Exception {
        UUID lot = lot("QUANTITY", 2);
        UUID other = lot("QUANTITY", 1);
        String key = UUID.randomUUID().toString();
        String worker = token("WAREHOUSE_WORKER", warehouseA);
        String body = "{\"version\":1,\"note\":\"bin 3\"}";

        var first = send(worker, lot, key, body);
        var replay = send(worker, lot, key, body);

        assertThat(first.getStatus()).isEqualTo(200);
        assertThat(replay.getStatus()).isEqualTo(200);
        assertThat(json.readTree(replay.getContentAsString())).isEqualTo(json.readTree(first.getContentAsString()));
        assertThat(events(lot, TOPIC)).hasSize(1);
        assertThat(events(lot, "audit.events")).hasSize(1);
        assertThat(totals()).isEqualTo("5:1:2");
        problem(send(worker, lot, key, "{\"version\":1,\"note\":\"bin 4\"}"), 422, "IDEMPOTENCY_KEY_REUSED");
        problem(send(worker, other, key, body), 422, "IDEMPOTENCY_KEY_REUSED");

        JsonNode missing = problem(send(worker, other, null, BODY), 400, "VALIDATION_FAILED");
        assertThat(missing.path("errors").get(0).path("field").asString()).isEqualTo("Idempotency-Key");
        problem(send(worker, other, "abc", BODY), 400, "VALIDATION_FAILED");
        assertThat(row(other)).containsEntry("status", "DISPOSAL_REQUESTED");
        assertThat(totals()).isEqualTo("5:1:2");
    }

    /** Criterion 4, 6 and 7, E1 to E3. */
    @Test
    void onlyStaffOfTheLotsWarehouseRecordADisposal() throws Exception {
        UUID lot = lot("QUANTITY", 2);
        String key = UUID.randomUUID().toString();
        problem(send(null, lot, key, BODY), 401, "UNAUTHENTICATED");
        problem(send("Bearer not-a-token", lot, key, BODY), 401, "UNAUTHENTICATED");
        problem(send(sellerToken(), lot, key, BODY), 403, "ACCESS_DENIED");
        problem(send(admin(), lot, key, BODY), 403, "ACCESS_DENIED");
        for (String role : List.of("WAREHOUSE_MANAGER", "WAREHOUSE_WORKER")) {
            problem(send(token(role, warehouseB), lot, key, BODY), 404, "RESOURCE_NOT_FOUND");
            problem(send(token(role), lot, key, BODY), 404, "RESOURCE_NOT_FOUND");
        }
        problem(record(UUID.randomUUID(), BODY), 404, "RESOURCE_NOT_FOUND");
        assertNotDisposed(lot);
    }

    /** No rule stops it: the goods of a deactivated warehouse still have to leave. */
    @Test
    void aLotOfAnInactiveWarehouseCanBeDisposed() throws Exception {
        jdbc.sql("""
                        INSERT INTO warehouse_summary (warehouse_id, code, name, country, active, source_version)
                        VALUES (?, ?, 'Old hall', 'DE', false, 2)""")
                .params(warehouseA, "W-" + warehouseA.toString().substring(24)).update();
        UUID lot = lot("QUANTITY", 2);

        assertThat(record(lot, BODY).getStatus()).isEqualTo(200);
    }

    /** Quarantined goods are not part of the available total, so no alert starts or ends. */
    @Test
    void aDisposalRaisesNoLowStockAlert() throws Exception {
        for (var state : List.of(Map.entry(4, "OK"), Map.entry(10, "LOW"))) {
            jdbc.sql("DELETE FROM low_stock_threshold WHERE product_id = ?").param(product).update();
            threshold(product, seller, state.getKey(), state.getValue());

            assertThat(record(lot("QUANTITY", 2), BODY).getStatus()).isEqualTo(200);

            assertThat(events(product, "inventory.stock.events")).isEmpty();
            assertThat(jdbc.sql("SELECT alert_state FROM low_stock_threshold WHERE product_id = ?").param(product)
                    .query(String.class).single()).isEqualTo(state.getValue());
        }
    }

    /** Criterion 2: without the audit entry nothing is kept, and the key is free for the retry. */
    @Test
    void aFailureLeavesNothingBehind() throws Exception {
        UUID lot = lot("SERIALIZED", 1);
        UUID unit = quarantinedUnit(lot);
        String key = UUID.randomUUID().toString();
        String worker = token("WAREHOUSE_WORKER", warehouseA);
        executeAsOwner("""
                CREATE FUNCTION fail_disposal_audit() RETURNS trigger LANGUAGE plpgsql AS
                'BEGIN RAISE EXCEPTION ''injected''; END';
                CREATE TRIGGER fail_disposal_audit BEFORE INSERT ON outbox_event FOR EACH ROW
                WHEN (NEW.topic = 'audit.events' AND NEW.subject = '%s') EXECUTE FUNCTION fail_disposal_audit()"""
                .formatted(lot));
        try {
            assertThat(send(worker, lot, key, BODY).getStatus()).isEqualTo(500);
        } finally {
            executeAsOwner("DROP TRIGGER fail_disposal_audit ON outbox_event; DROP FUNCTION fail_disposal_audit()");
        }
        assertNotDisposed(lot);
        assertThat(jdbc.sql("SELECT status FROM inventory_unit WHERE id = ?").param(unit).query(String.class)
                .single()).isEqualTo("QUARANTINED");

        assertThat(send(worker, lot, key, BODY).getStatus()).isEqualTo(200);
    }

    /** BR-2, BR-4: two workers at the same moment, both held at the product's row lock; one records it. */
    @Test
    void ofTwoSimultaneousRecordingsOneWins() throws Exception {
        UUID lot = lot("SERIALIZED", 1);
        UUID unit = quarantinedUnit(lot);
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<MockHttpServletResponse>> calls = new ArrayList<>();
            try (Connection holder = dataSource.getConnection()) {
                holder.setAutoCommit(false);
                try (PreparedStatement statement = holder.prepareStatement(
                        "SELECT 1 FROM product_stock WHERE product_id = ? FOR UPDATE")) {
                    statement.setObject(1, product);
                    statement.executeQuery();
                }
                for (int worker = 0; worker < 2; worker++) {
                    calls.add(pool.submit(() -> send(staff("WAREHOUSE_WORKER", warehouseA), lot,
                            UUID.randomUUID().toString(), BODY)));
                }
                await().atMost(Duration.ofSeconds(30)).until(() -> jdbc.sql("""
                                SELECT count(*) FROM pg_stat_activity
                                WHERE wait_event_type = 'Lock' AND query LIKE '%FROM product_stock%FOR UPDATE%'""")
                        .query(Long.class).single() == 2);
                holder.commit();
            }
            var responses = List.of(calls.get(0).get(), calls.get(1).get());

            assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(200, 409);
            problem(responses.stream().filter(r -> r.getStatus() == 409).findFirst().orElseThrow(), 409,
                    "LOT_NOT_AWAITING_DISPOSAL");
        }
        assertThat(events(lot, TOPIC)).hasSize(1);
        assertThat(events(lot, "audit.events")).hasSize(1);
        assertThat(totals()).isEqualTo("5:1:3");
        assertThat(jdbc.sql("SELECT count(*) FROM inventory_unit_history WHERE unit_id = ?").param(unit)
                .query(Long.class).single()).isEqualTo(1);
    }

    private void assertNotDisposed(UUID lot) {
        assertThat(row(lot)).containsEntry("status", "DISPOSAL_REQUESTED").containsEntry("version", 1L)
                .containsEntry("disposed_at", null);
        assertThat(events(lot, TOPIC)).isEmpty();
        assertThat(events(lot, "audit.events")).isEmpty();
        assertThat(totals()).isEqualTo("5:1:4");
    }

    private String totals() {
        return jdbc.sql("SELECT on_hand || ':' || reserved || ':' || quarantined FROM product_stock WHERE product_id = ?")
                .param(product).query(String.class).single();
    }

    private String token(String role, UUID... warehouses) {
        return "Bearer " + TestTokens.token(user.toString(), List.of(role), null,
                java.util.Arrays.stream(warehouses).map(UUID::toString).toList());
    }

    private MockHttpServletResponse record(UUID lot, String body) throws Exception {
        return send(token("WAREHOUSE_WORKER", warehouseA), lot, UUID.randomUUID().toString(), body);
    }

    private MockHttpServletResponse send(String authorization, UUID lot, String key, String body) throws Exception {
        var request = post("/api/v1/ops/quarantine-lots/{id}/record-disposal", lot)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private JsonNode problem(MockHttpServletResponse response, int status, String code) throws Exception {
        JsonNode problem = json.readTree(response.getContentAsString());
        assertThat(response.getStatus()).as(problem.toString()).isEqualTo(status);
        assertThat(problem.path("code").asString()).isEqualTo(code);
        return problem;
    }

    /** A lot in warehouse A whose disposal the seller requested, at version 1. */
    private UUID lot(String trackingMode, int quantity) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO quarantine_lot (id, lot_number, seller_id, product_id, sku, tracking_mode,
                            warehouse_id, location_id, quantity, source_type, source_shipment_id,
                            source_shipment_number, source_shipment_line_id, status, decision, decided_at,
                            decided_by, version)
                        VALUES (?, 'QL-' || lpad(nextval('quarantine_lot_number_seq')::text, 8, '0'), ?, ?, 'PHONE',
                            ?, ?, ?, ?, 'INSPECTION', ?, 'IN-00000007', ?, 'DISPOSAL_REQUESTED', 'DISPOSE', now(), ?,
                            1)""")
                .params(id, seller, product, trackingMode, warehouseA, location, quantity, shipment, UUID.randomUUID(),
                        UUID.randomUUID())
                .update();
        return id;
    }

    private UUID quarantinedUnit(UUID lot) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO inventory_unit (id, barcode, seller_id, product_id, warehouse_id, location_id,
                            status, quarantine_lot_id, quarantine_reason_code, source_shipment_id)
                        VALUES (?, ?, ?, ?, ?, ?, 'QUARANTINED', ?, 'DEFECTIVE', ?)""")
                .params(id, barcode(), seller, product, warehouseA, location, lot, shipment)
                .update();
        return id;
    }

    private Map<String, Object> row(UUID lot) {
        return jdbc.sql("SELECT * FROM quarantine_lot WHERE id = ?").param(lot).query().singleRow();
    }

    private List<JsonNode> events(UUID subject, String topic) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? AND topic = ?")
                .params(subject.toString(), topic).query(String.class).list().stream().map(json::readTree).toList();
    }
}
