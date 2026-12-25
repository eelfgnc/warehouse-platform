package com.wfp.inventory.quarantine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.wfp.inventory.support.SellerViewTestBase;
import com.wfp.inventory.support.TestTokens;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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

/** UC-INVENTORY-006: the seller decides what happens to a quarantine lot. */
@ExtendWith(OutputCaptureExtension.class)
class QuarantineDecisionIntegrationTest extends SellerViewTestBase {

    private static final String TOPIC = "inventory.quarantine-lot.events";
    private static final String DISPOSE = "{\"version\":0,\"decision\":\"DISPOSE\"}";

    @Autowired DataSource dataSource;

    private final UUID warehouse = UUID.randomUUID();
    private final UUID location = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();
    private final UUID shipment = UUID.randomUUID();
    private UUID product;
    private UUID lot;

    @BeforeEach
    void aLot() {
        product = product("PHONE");
        jdbc.sql("""
                        INSERT INTO location_summary (location_id, warehouse_id, code, type, active, source_version)
                        VALUES (?, ?, 'Q-07', 'QUARANTINE', true, 1)""")
                .params(location, warehouse).update();
        totals(product, seller, 5, 1, 2, "2026-01-01T00:00:00Z");
        lot = lot("QUANTITY");
    }

    /** Criterion 1, A1: status, one event without recipient, one audit entry; no counter changes. */
    @Test
    void disposeRequestsADisposal() throws Exception {
        var response = decide(lot, DISPOSE);

        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode body = json.readTree(response.getContentAsString());
        assertThat(body.path("status").asString()).isEqualTo("DISPOSAL_REQUESTED");
        assertThat(body.path("decision").asString()).isEqualTo("DISPOSE");
        assertThat(body.path("decidedAt").asString()).isNotBlank();
        assertThat(body.path("version").asInt()).isEqualTo(1);
        assertThat(body.path("returnRecipient").isMissingNode()).isTrue();
        assertThat(body.propertyNames()).doesNotContain("warehouseId", "locationId", "locationCode",
                "decidedByUserId");
        assertThat(row(lot)).containsEntry("status", "DISPOSAL_REQUESTED").containsEntry("decided_by", user)
                .containsEntry("updated_by", user).containsEntry("return_recipient_name", null);

        JsonNode envelope = events(lot, TOPIC).getFirst();
        assertThat(events(lot, TOPIC)).hasSize(1);
        assertThat(envelope.path("type").asString()).isEqualTo("inventory.QuarantineDispositionDecided.v1");
        assertThat(envelope.path("subject").asString()).isEqualTo(lot.toString());
        assertThat(envelope.path("sellerid").asString()).isEqualTo(seller.toString());
        JsonNode data = envelope.path("data");
        // warehouse-service needs lotId to quantity and decision to open its disposal task
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("lotId", "lotNumber", "sellerId", "warehouseId",
                "locationId", "locationCode", "productId", "sku", "trackingMode", "quantity", "units", "sourceType",
                "sourceShipmentId", "sourceShipmentNumber", "decision", "decidedByUserId", "decidedAt");
        assertThat(data.path("lotNumber").asString()).isEqualTo(row(lot).get("lot_number"));
        assertThat(data.path("warehouseId").asString()).isEqualTo(warehouse.toString());
        assertThat(data.path("locationId").asString()).isEqualTo(location.toString());
        assertThat(data.path("locationCode").asString()).isEqualTo("Q-07");
        assertThat(data.path("productId").asString()).isEqualTo(product.toString());
        assertThat(data.path("quantity").asInt()).isEqualTo(2);
        assertThat(data.path("units").isArray()).isTrue();
        assertThat(data.path("units").size()).isZero();
        assertThat(data.path("sourceShipmentId").asString()).isEqualTo(shipment.toString());
        assertThat(data.path("decision").asString()).isEqualTo("DISPOSE");
        assertThat(data.path("decidedByUserId").asString()).isEqualTo(user.toString());
        assertThat(data.path("decidedAt").asString()).isEqualTo(body.path("decidedAt").asString());

        List<JsonNode> audits = events(lot, "audit.events");
        assertThat(audits).hasSize(1);
        JsonNode audit = audits.getFirst().path("data");
        assertThat(audit.path("action").asString()).isEqualTo("QUARANTINE_DECISION_MADE");
        assertThat(audit.path("actorId").asString()).isEqualTo(user.toString());
        assertThat(audit.path("actorRoles").get(0).asString()).isEqualTo("SELLER");
        assertThat(audit.path("sellerId").asString()).isEqualTo(seller.toString());
        assertThat(audit.path("warehouseId").asString()).isEqualTo(warehouse.toString());
        assertThat(audit.path("resourceType").asString()).isEqualTo("QUARANTINE_LOT");
        assertThat(audit.path("details").propertyNames()).containsExactlyInAnyOrder("lotNumber", "decision");

        assertThat(jdbc.sql("""
                        SELECT on_hand || ':' || reserved || ':' || quarantined FROM product_stock
                        WHERE product_id = ?""").param(product).query(String.class).single()).isEqualTo("5:1:2");
    }

    /** Criteria 2, 6 and BR-4, BR-6: the recipient is stored and published as sent, and nowhere else. */
    @Test
    void aReturnKeepsTheRecipientAsSent(CapturedOutput output) throws Exception {
        Map<String, Object> recipient = recipient();
        recipient.put("name", "  Zelda Quixote ");
        Map<String, Object> address = address(recipient);
        address.put("line2", "Hinterhaus 9");
        address.put("region", "  ");

        var response = decide(lot, returnBody(recipient));

        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode body = json.readTree(response.getContentAsString());
        assertThat(body.path("status").asString()).isEqualTo("RETURN_REQUESTED");
        assertThat(body.path("returnRecipient").path("name").asString()).isEqualTo("  Zelda Quixote ");
        JsonNode sent = events(lot, TOPIC).getFirst().path("data").path("returnRecipient");
        assertThat(sent.propertyNames()).containsExactlyInAnyOrder("name", "phone", "email", "address");
        assertThat(sent.path("name").asString()).isEqualTo("  Zelda Quixote ");
        assertThat(sent.path("phone").asString()).isEqualTo("+4930998877");
        assertThat(sent.path("email").asString()).isEqualTo("zelda@example.org");
        // a blank optional value is left out
        assertThat(sent.path("address").propertyNames())
                .containsExactlyInAnyOrder("line1", "line2", "city", "postalCode", "country");
        assertThat(sent.path("address").path("line2").asString()).isEqualTo("Hinterhaus 9");
        assertThat(row(lot)).containsEntry("return_address_line1", "Quittenweg 17")
                .containsEntry("return_address_region", null);
        List<JsonNode> audits = events(lot, "audit.events");
        assertThat(audits).hasSize(1);
        assertThat(audits.getFirst().toString()).doesNotContain("Zelda", "+4930998877", "zelda@", "Quittenweg",
                "Hinterhaus", "Wuppertal");
        assertThat(output.getAll()).doesNotContain("Zelda", "+4930998877", "zelda@", "Quittenweg", "Hinterhaus");
    }

    /** A serialized lot: the event lists the units, which stay QUARANTINED until disposal or picking. */
    @Test
    void theUnitsOfASerializedLotAreListedAndKeepTheirStatus() throws Exception {
        UUID serialized = lot("SERIALIZED");
        String barcode = barcode();
        UUID unit = unit(seller, product, barcode, "AVAILABLE", "2026-01-01T00:00:00Z");
        jdbc.sql("""
                        UPDATE inventory_unit SET status = 'QUARANTINED', quarantine_lot_id = ?,
                            quarantine_reason_code = 'DEFECTIVE' WHERE id = ?""")
                .params(serialized, unit).update();

        assertThat(decide(serialized, DISPOSE).getStatus()).isEqualTo(200);

        JsonNode units = events(serialized, TOPIC).getFirst().path("data").path("units");
        assertThat(units.size()).isEqualTo(1);
        assertThat(units.get(0).propertyNames())
                .containsExactlyInAnyOrder("unitId", "barcode", "manufacturerSerial", "reasonCode");
        assertThat(units.get(0).path("unitId").asString()).isEqualTo(unit.toString());
        assertThat(units.get(0).path("barcode").asString()).isEqualTo(barcode);
        assertThat(units.get(0).path("reasonCode").asString()).isEqualTo("DEFECTIVE");
        assertThat(jdbc.sql("SELECT status FROM inventory_unit WHERE id = ?").param(unit).query(String.class)
                .single()).isEqualTo("QUARANTINED");
        assertThat(jdbc.sql("SELECT count(*) FROM inventory_unit_history WHERE unit_id = ?").param(unit)
                .query(Long.class).single()).isZero();
    }

    /** Criterion 3, E6. */
    @Test
    void anIncompleteRecipientIsRequired() throws Exception {
        for (String field : List.of("name", "phone", "email", "address", "address.line1", "address.city",
                "address.postalCode", "address.country")) {
            for (String value : new String[] {null, " "}) {
                if (value != null && field.equals("address")) {
                    continue;
                }
                Map<String, Object> recipient = recipient();
                Map<String, Object> target = field.startsWith("address.") ? address(recipient) : recipient;
                String name = field.substring(field.indexOf('.') + 1);
                if (value == null) {
                    target.remove(name);
                } else {
                    target.put(name, value);
                }

                JsonNode problem = problem(decide(lot, returnBody(recipient)), 422, "RETURN_RECIPIENT_REQUIRED");

                assertThat(problem.path("errors").get(0).path("field").asString())
                        .isEqualTo("returnRecipient." + field);
            }
        }
        JsonNode problem = problem(decide(lot, "{\"version\":0,\"decision\":\"RETURN_TO_SELLER\"}"), 422,
                "RETURN_RECIPIENT_REQUIRED");
        assertThat(problem.path("errors").get(0).path("field").asString()).isEqualTo("returnRecipient");
        assertNothingDecided();
    }

    /** Criterion 4, E7 and the validations table. */
    @Test
    void invalidValuesAreRejected() throws Exception {
        Map<String, String> invalid = new LinkedHashMap<>();
        invalid.put("phone", "0555123");
        invalid.put("email", "not-an-address");
        invalid.put("name", "n".repeat(201));
        invalid.put("address.line1", "l".repeat(201));
        invalid.put("address.line2", "l".repeat(201));
        invalid.put("address.city", "c".repeat(101));
        invalid.put("address.postalCode", "1".repeat(21));
        invalid.put("address.region", "r".repeat(101));
        invalid.put("address.country", "XX");
        for (var entry : invalid.entrySet()) {
            Map<String, Object> recipient = recipient();
            Map<String, Object> target = entry.getKey().startsWith("address.") ? address(recipient) : recipient;
            target.put(entry.getKey().substring(entry.getKey().indexOf('.') + 1), entry.getValue());

            JsonNode problem = problem(decide(lot, returnBody(recipient)), 422, "VALIDATION_FAILED");

            assertThat(problem.path("errors").get(0).path("field").asString())
                    .isEqualTo("returnRecipient." + entry.getKey());
        }
        for (String body : List.of("{\"version\":0,\"decision\":\"BURN\"}", "{\"decision\":\"DISPOSE\"}",
                "{\"version\":0}", "{\"version\":0,\"decision\":\"DISPOSE\",\"returnRecipient\":{}}",
                "{\"version\":0,\"decision\":\"DISPOSE\",\"returnRecipient\":"
                        + json.writeValueAsString(recipient()) + "}")) {
            problem(decide(lot, body), 422, "VALIDATION_FAILED");
        }
        problem(decide(lot, "{\"version\":0,\"decision\":1}"), 400, "MALFORMED_REQUEST");
        problem(decide(lot, "{"), 400, "MALFORMED_REQUEST");
        assertNothingDecided();
    }

    /** Criterion 5, E4, E5, BR-1: the status is checked before the version. */
    @Test
    void theDecisionIsFinalAndNeedsTheCurrentVersion() throws Exception {
        problem(decide(lot, "{\"version\":7,\"decision\":\"DISPOSE\"}"), 409, "CONCURRENT_MODIFICATION");
        assertThat(decide(lot, DISPOSE).getStatus()).isEqualTo(200);

        problem(decide(lot, returnBody(recipient())), 409, "QUARANTINE_DECISION_ALREADY_MADE");
        problem(decide(lot, "{\"version\":1,\"decision\":\"DISPOSE\"}"), 409, "QUARANTINE_DECISION_ALREADY_MADE");

        assertThat(row(lot)).containsEntry("decision", "DISPOSE").containsEntry("version", 1L);
        assertThat(events(lot, TOPIC)).hasSize(1);
    }

    /** Criterion 7, A3, E8. */
    @Test
    void theIdempotencyKeyDecidesOnce() throws Exception {
        UUID other = lot("QUANTITY");
        String key = UUID.randomUUID().toString();
        String body = returnBody(recipient());

        var first = send(token("SELLER"), lot, key, body);
        var replay = send(token("SELLER"), lot, key, body);

        assertThat(first.getStatus()).isEqualTo(200);
        assertThat(replay.getStatus()).isEqualTo(200);
        assertThat(json.readTree(replay.getContentAsString())).isEqualTo(json.readTree(first.getContentAsString()));
        assertThat(events(lot, TOPIC)).hasSize(1);
        assertThat(events(lot, "audit.events")).hasSize(1);
        problem(send(token("SELLER"), lot, key, DISPOSE), 422, "IDEMPOTENCY_KEY_REUSED");
        problem(send(token("SELLER"), other, key, body), 422, "IDEMPOTENCY_KEY_REUSED");

        JsonNode missing = problem(send(token("SELLER"), other, null, DISPOSE), 400, "VALIDATION_FAILED");
        assertThat(missing.path("errors").get(0).path("field").asString()).isEqualTo("Idempotency-Key");
        problem(send(token("SELLER"), other, "abc", DISPOSE), 400, "VALIDATION_FAILED");
        assertThat(row(other)).containsEntry("status", "AWAITING_DECISION");
    }

    /** A rejected request leaves the key free for the corrected one. */
    @Test
    void theKeyOfARejectedRequestCanBeUsedAgain() throws Exception {
        String key = UUID.randomUUID().toString();
        problem(send(token("SELLER"), lot, key, "{\"version\":0,\"decision\":\"RETURN_TO_SELLER\"}"), 422,
                "RETURN_RECIPIENT_REQUIRED");

        assertThat(send(token("SELLER"), lot, key, returnBody(recipient())).getStatus()).isEqualTo(200);
    }

    /** E1, E2, E3 and the tenancy criterion. */
    @Test
    void onlyTheOwningSellerDecides() throws Exception {
        problem(send(null, lot, UUID.randomUUID().toString(), DISPOSE), 401, "UNAUTHENTICATED");
        for (String role : List.of("ADMIN", "WAREHOUSE_WORKER", "WAREHOUSE_MANAGER")) {
            problem(send(token(role), lot, UUID.randomUUID().toString(), DISPOSE), 403, "ACCESS_DENIED");
        }
        String stranger = "Bearer " + TestTokens.token(UUID.randomUUID().toString(), List.of("SELLER"),
                UUID.randomUUID().toString(), null);
        problem(send(stranger, lot, UUID.randomUUID().toString(), DISPOSE), 404, "RESOURCE_NOT_FOUND");
        // an admin role does not widen what a seller may decide
        String both = "Bearer " + TestTokens.token(UUID.randomUUID().toString(), List.of("SELLER", "ADMIN"),
                UUID.randomUUID().toString(), null);
        problem(send(both, lot, UUID.randomUUID().toString(), DISPOSE), 404, "RESOURCE_NOT_FOUND");
        problem(decide(UUID.randomUUID(), DISPOSE), 404, "RESOURCE_NOT_FOUND");
        assertNothingDecided();
    }

    /** BR-1: two decisions at the same moment, both held at the lot's row lock; exactly one wins. */
    @Test
    void ofTwoSimultaneousDecisionsOneWins() throws Exception {
        String dispose = DISPOSE;
        String giveBack = returnBody(recipient());
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<MockHttpServletResponse>> calls = new ArrayList<>();
            try (Connection holder = dataSource.getConnection()) {
                holder.setAutoCommit(false);
                try (PreparedStatement statement = holder.prepareStatement(
                        "SELECT 1 FROM quarantine_lot WHERE id = ? FOR UPDATE")) {
                    statement.setObject(1, lot);
                    statement.executeQuery();
                }
                calls.add(pool.submit(() -> decide(lot, dispose)));
                calls.add(pool.submit(() -> decide(lot, giveBack)));
                await().atMost(Duration.ofSeconds(30)).until(() -> jdbc.sql("""
                                SELECT count(*) FROM pg_stat_activity
                                WHERE wait_event_type = 'Lock' AND query LIKE '%FROM quarantine_lot%FOR UPDATE%'""")
                        .query(Long.class).single() == 2);
                holder.commit();
            }
            var responses = List.of(calls.get(0).get(), calls.get(1).get());

            assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(200, 409);
            var loser = responses.stream().filter(r -> r.getStatus() == 409).findFirst().orElseThrow();
            problem(loser, 409, "QUARANTINE_DECISION_ALREADY_MADE");
        }
        assertThat(events(lot, TOPIC)).hasSize(1);
        assertThat(events(lot, "audit.events")).hasSize(1);
        assertThat(row(lot)).containsEntry("version", 1L);
    }

    private void assertNothingDecided() {
        assertThat(row(lot)).containsEntry("status", "AWAITING_DECISION").containsEntry("decision", null)
                .containsEntry("version", 0L);
        assertThat(events(lot, TOPIC)).isEmpty();
        assertThat(events(lot, "audit.events")).isEmpty();
    }

    private String token(String role) {
        return "Bearer " + TestTokens.token(user.toString(), List.of(role),
                role.equals("SELLER") ? seller.toString() : null, null);
    }

    private MockHttpServletResponse decide(UUID lotId, String body) throws Exception {
        return send(token("SELLER"), lotId, UUID.randomUUID().toString(), body);
    }

    private MockHttpServletResponse send(String authorization, UUID lotId, String key, String body) throws Exception {
        var request = post("/api/v1/quarantine-lots/{id}/decide", lotId).contentType(MediaType.APPLICATION_JSON)
                .content(body);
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

    private static Map<String, Object> recipient() {
        Map<String, Object> address = new LinkedHashMap<>();
        address.put("line1", "Quittenweg 17");
        address.put("city", "Wuppertal");
        address.put("postalCode", "42103");
        address.put("country", "DE");
        Map<String, Object> recipient = new LinkedHashMap<>();
        recipient.put("name", "Zelda Quixote");
        recipient.put("phone", "+4930998877");
        recipient.put("email", "zelda@example.org");
        recipient.put("address", address);
        return recipient;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> address(Map<String, Object> recipient) {
        return (Map<String, Object>) recipient.get("address");
    }

    private String returnBody(Map<String, Object> recipient) {
        return json.writeValueAsString(Map.of("version", 0, "decision", "RETURN_TO_SELLER",
                "returnRecipient", recipient));
    }

    private UUID lot(String trackingMode) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO quarantine_lot (id, lot_number, seller_id, product_id, sku, tracking_mode,
                            warehouse_id, location_id, quantity, source_type, source_shipment_id,
                            source_shipment_number, source_shipment_line_id)
                        VALUES (?, 'QL-' || lpad(nextval('quarantine_lot_number_seq')::text, 8, '0'), ?, ?, 'PHONE',
                            ?, ?, ?, 2, 'INSPECTION', ?, 'IN-00000007', ?)""")
                .params(id, seller, product, trackingMode, warehouse, location, shipment, UUID.randomUUID())
                .update();
        return id;
    }

    private Map<String, Object> row(UUID lotId) {
        return jdbc.sql("SELECT * FROM quarantine_lot WHERE id = ?").param(lotId).query().singleRow();
    }

    private List<JsonNode> events(UUID lotId, String topic) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? AND topic = ?")
                .params(lotId.toString(), topic).query(String.class).list().stream().map(json::readTree).toList();
    }
}
