package com.wfp.inbound.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inbound.common.idempotency.IdempotencyService;
import com.wfp.inbound.support.TestTokens;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/**
 * UC-INBOUND-010 (record put away), with its history in UC-INBOUND-007. A test name starts with the use case, then
 * criterion (ac, in the order of the use case), flow (a, e) or rule (br).
 */
class PutAwayIntegrationTest extends ShipmentTestBase {

    private static final String OPS = "/api/v1/ops/inbound-shipments";
    private static final String PUT_AWAY = "inbound.InboundPutAwayRecorded.v1";
    private static final String COMPLETED = "inbound.InboundShipmentCompleted.v1";

    @Autowired DataSource dataSource;

    private final UUID staffId = UUID.randomUUID();
    private String worker;
    private String manager;
    private UUID shelf;
    private UUID otherShelf;
    private UUID quarantine;

    @BeforeEach
    void staffAndLocations() {
        worker = staffToken("WAREHOUSE_WORKER", warehouse);
        manager = staffToken("WAREHOUSE_MANAGER", warehouse);
        shelf = location(warehouse, "A-01", "STORAGE", true);
        otherShelf = location(warehouse, "B-01", "STORAGE", true);
        quarantine = location(warehouse, "Q-01", "QUARANTINE", true);
    }

    @Test
    void uc010_ac1_a1_aPartialPutAwayKeepsTheShipmentInspected() throws Exception {
        JsonNode shipment = inspected(10, 0, 1, 0);

        place(worker, shipment, quantity(shipment, 0, shelf, 4)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INSPECTED"))
                .andExpect(jsonPath("$.version").value(4))
                .andExpect(jsonPath("$.completedAt").doesNotExist())
                .andExpect(jsonPath("$.lines[0].putAwayQuantity").value(4))
                .andExpect(jsonPath("$.lines[0].remainingPutAwayQuantity").value(6));

        assertThat(stored(shipment, 0)).isEqualTo(4);
        assertThat(outbox(shipment, PUT_AWAY)).hasSize(1);
        assertThat(audit(shipment)).hasSize(1);
        assertThat(outbox(shipment, COMPLETED)).isEmpty();
    }

    @Test
    void uc010_ac2_ac8_a2_br4_br6_theLastPutAwayCompletesTheShipment() throws Exception {
        JsonNode shipment = inspected(10, 0, 3, 1);
        List<String> barcodes = barcodes(shipment, "ACCEPTED");

        JsonNode first = read(place(worker, shipment, quantity(shipment, 0, shelf, 4),
                units(shipment, 1, shelf, barcodes.get(1))).andExpect(status().isOk()));
        JsonNode answer = read(place(manager, shipment, quantity(shipment, 0, shelf, 2),
                quantity(shipment, 0, otherShelf, 4),
                units(shipment, 1, otherShelf, barcodes.get(2), barcodes.get(0))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.completedByUserId").value(staffId.toString()))
                .andExpect(jsonPath("$.lines[0].putAwayQuantity").value(10))
                .andExpect(jsonPath("$.lines[1].putAwayQuantity").value(3)));

        List<JsonNode> events = outbox(shipment, PUT_AWAY);
        assertThat(events).hasSize(2);
        assertThat(events.getFirst().get("sellerid").asString()).isEqualTo(sellerId.toString());
        JsonNode data = events.get(1).get("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("shipmentId", "shipmentNumber", "sellerId",
                "warehouseId", "putAwayId", "items", "recordedByUserId", "recordedAt");
        assertThat(data.get("shipmentId").asString()).isEqualTo(id(shipment).toString());
        assertThat(data.get("warehouseId").asString()).isEqualTo(warehouse.toString());
        assertThat(data.get("recordedByUserId").asString()).isEqualTo(staffId.toString());
        assertThat(data.get("recordedAt")).isEqualTo(answer.get("completedAt"));
        assertThat(data.get("putAwayId")).isEqualTo(answer.at("/putAways/1/putAwayId"))
                .isNotEqualTo(events.getFirst().at("/data/putAwayId"));
        assertThat(data.at("/items/0")).isEqualTo(json.readTree("{\"productId\":\"" + mug
                + "\",\"trackingMode\":\"QUANTITY\",\"locationId\":\"" + shelf + "\",\"quantity\":2,\"units\":[]}"));
        assertThat(data.at("/items/1/quantity").asInt()).isEqualTo(4);
        // exactly the units of this put away, with the identity they got at inspection
        JsonNode inspectedUnits = shipment.at("/lines/1/units");
        assertThat(data.at("/items/2/units")).isEqualTo(json.readTree("["
                + eventUnit(inspectedUnits, 2) + "," + eventUnit(inspectedUnits, 0) + "]"));
        assertThat(data.at("/items/2/quantity").asInt()).isEqualTo(2);
        assertThat(data.at("/items/2/trackingMode").asString()).isEqualTo("SERIALIZED");
        assertThat(events.getFirst().at("/data/items/1/units")).isEqualTo(
                json.readTree("[" + eventUnit(inspectedUnits, 1) + "]"));

        List<JsonNode> completed = outbox(shipment, COMPLETED);
        assertThat(completed).hasSize(1);
        JsonNode done = completed.getFirst().get("data");
        assertThat(done.get("completedByUserId").asString()).isEqualTo(staffId.toString());
        assertThat(done.get("completedAt")).isEqualTo(answer.get("completedAt"));
        assertThat(done.at("/lines/0")).isEqualTo(json.readTree("{\"productId\":\"" + mug + "\",\"sku\":\"MUG\","
                + "\"expectedQuantity\":10,\"receivedQuantity\":10,\"acceptedQuantity\":10,\"rejectedQuantity\":0,"
                + "\"putAwayQuantity\":10}"));
        assertThat(done.at("/lines/1/putAwayQuantity").asInt()).isEqualTo(3);

        List<JsonNode> audit = audit(shipment);
        assertThat(audit).hasSize(2);
        assertThat(audit.get(1).get("actorId").asString()).isEqualTo(staffId.toString());
        assertThat(audit.get(1).get("sellerId").asString()).isEqualTo(sellerId.toString());
        assertThat(audit.get(1).get("warehouseId").asString()).isEqualTo(warehouse.toString());
        // quantities per product, no locations: the seller can see the entry
        assertThat(audit.get(1).get("details")).isEqualTo(json.readTree("{\"shipmentNumber\":\"" + number(shipment)
                + "\",\"putAwayId\":" + data.get("putAwayId") + ",\"items\":[{\"sku\":\"MUG\",\"quantity\":6},"
                + "{\"sku\":\"PHONE\",\"quantity\":2}]}"));
        assertThat(first.at("/status").asString()).isEqualTo("INSPECTED");
    }

    // UC-INBOUND-007: the staff detail shows the history; UC-INBOUND-006: the seller sees only the quantities
    @Test
    void uc007_ac4_theDetailShowsTheHistoryWithCurrentLocationCodes() throws Exception {
        JsonNode shipment = inspected(5, 0, 2, 1);
        List<String> barcodes = barcodes(shipment, "ACCEPTED");
        place(worker, shipment, quantity(shipment, 0, otherShelf, 1), quantity(shipment, 0, shelf, 2),
                units(shipment, 1, shelf, barcodes.get(0))).andExpect(status().isOk());
        jdbc.sql("UPDATE location_summary SET code = 'A-02', active = false WHERE location_id = ?").param(shelf)
                .update();

        JsonNode detail = read(send(get(OPS + "/" + id(shipment)), manager, null).andExpect(status().isOk()));

        assertThat(detail.get("putAways")).hasSize(1);
        JsonNode putAway = detail.at("/putAways/0");
        assertThat(putAway.get("recordedByUserId").asString()).isEqualTo(staffId.toString());
        assertThat(putAway.get("recordedAt").asString()).isNotBlank();
        String mugs = lineId(shipment, 0);
        assertThat(putAway.get("items")).isEqualTo(json.readTree("["
                + "{\"lineId\":\"" + mugs + "\",\"locationId\":\"" + shelf + "\",\"locationCode\":\"A-02\","
                + "\"quantity\":2,\"unitBarcodes\":[]},"
                + "{\"lineId\":\"" + mugs + "\",\"locationId\":\"" + otherShelf + "\",\"locationCode\":\"B-01\","
                + "\"quantity\":1,\"unitBarcodes\":[]},"
                + "{\"lineId\":\"" + lineId(shipment, 1) + "\",\"locationId\":\"" + shelf
                + "\",\"locationCode\":\"A-02\",\"quantity\":1,\"unitBarcodes\":[\"" + barcodes.get(0) + "\"]}]"));
        assertThat(detail.at("/lines/1/units/0/placed").asBoolean()).isTrue();
        assertThat(detail.at("/lines/1/units/0/locationId").asString()).isEqualTo(shelf.toString());
        assertThat(detail.at("/lines/1/units/0/locationCode").asString()).isEqualTo("A-02");
        for (int i : new int[] {1, 2}) {
            assertThat(detail.at("/lines/1/units/" + i + "/placed").asBoolean()).isFalse();
            assertThat(detail.at("/lines/1/units/" + i).has("locationCode")
                    && !detail.at("/lines/1/units/" + i + "/locationCode").isNull()).isFalse();
        }
        assertThat(detail.at("/quarantineLocationCode").asString()).isEqualTo("Q-01");

        String sellerView = send(get(PATH + "/" + id(shipment)), seller, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(sellerView).at("/lines/0/putAwayQuantity").asInt()).isEqualTo(3);
        assertThat(sellerView).doesNotContain("putAways", "location", "A-02", shelf.toString());
    }

    @Test
    void uc010_ac3_e6_br3_noMoreThanAccepted() throws Exception {
        JsonNode shipment = inspected(5, 2, 1, 0);

        rejected(shipment, "PUT_AWAY_EXCEEDS_ACCEPTED", "items[0].quantity", quantity(shipment, 0, shelf, 6));
        rejected(shipment, "PUT_AWAY_EXCEEDS_ACCEPTED", "items[1].quantity", quantity(shipment, 0, shelf, 3),
                quantity(shipment, 0, otherShelf, 3));
        place(worker, shipment, quantity(shipment, 0, shelf, 4)).andExpect(status().isOk());
        place(worker, shipment, quantity(shipment, 0, shelf, 2)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PUT_AWAY_EXCEEDS_ACCEPTED"));
        assertThat(stored(shipment, 0)).isEqualTo(4);
    }

    @Test
    void uc010_ac4_a3_ofTwoPutAwaysThatTogetherExceedTheAcceptedQuantityOneWins() throws Exception {
        JsonNode shipment = inspected(10, 0, 1, 0);

        List<String> answers = atTheSameTime(shipment, quantity(shipment, 0, shelf, 6),
                quantity(shipment, 0, otherShelf, 6));

        assertThat(answers).containsExactlyInAnyOrder("200 ", "422 PUT_AWAY_EXCEEDS_ACCEPTED");
        assertThat(stored(shipment, 0)).isEqualTo(6);
        assertThat(count("inbound_put_away")).isEqualTo(1);
        assertThat(outbox(shipment, PUT_AWAY)).hasSize(1);
    }

    @Test
    void uc010_ac4_a3_br5_twoPutAwaysWithinTheLimitBothSucceed() throws Exception {
        JsonNode shipment = inspected(10, 0, 1, 0);

        List<String> answers = atTheSameTime(shipment, quantity(shipment, 0, shelf, 5),
                quantity(shipment, 0, otherShelf, 5));

        assertThat(answers).containsExactly("200 ", "200 ");
        assertThat(stored(shipment, 0)).isEqualTo(10);
        assertThat(outbox(shipment, PUT_AWAY)).hasSize(2);
    }

    @Test
    void uc010_br4_ofTwoPutAwaysOfTheSameUnitOneWins() throws Exception {
        JsonNode shipment = inspected(1, 0, 2, 0);
        String unit = barcodes(shipment, "ACCEPTED").get(0);

        List<String> answers = atTheSameTime(shipment, units(shipment, 1, shelf, unit),
                units(shipment, 1, otherShelf, unit));

        assertThat(answers).containsExactlyInAnyOrder("200 ", "422 UNKNOWN_UNIT_BARCODE");
        assertThat(stored(shipment, 1)).isEqualTo(1);
    }

    @Test
    void uc010_ac5_e7_br2_onlyAnActiveStorageLocationOfTheWarehouse() throws Exception {
        JsonNode shipment = inspected(5, 0, 1, 0);
        UUID elsewhere = location(warehouse("Street 9", false, true, "2026-01-01T00:00:00Z"), "A-01", "STORAGE", true);
        UUID inactive = location(warehouse, "C-01", "STORAGE", false);

        for (UUID bad : List.of(quarantine, inactive, elsewhere, UUID.randomUUID(),
                location(warehouse, "R-01", "RECEIVING", true))) {
            rejected(shipment, "INVALID_LOCATION", "items[1].locationId", quantity(shipment, 0, shelf, 1),
                    quantity(shipment, 0, bad, 1));
        }
    }

    @Test
    void uc010_ac6_e8_br9_barcodesMustNameOpenAcceptedUnitsOfTheLine() throws Exception {
        JsonNode other = inspected(1, 0, 1, 0);
        JsonNode shipment = inspected(1, 0, 2, 1);
        List<String> accepted = barcodes(shipment, "ACCEPTED");
        String open = accepted.get(0);

        for (String bad : List.of(barcodes(shipment, "REJECTED").get(0), barcodes(other, "ACCEPTED").get(0),
                open.toLowerCase(), "IU9999999999", " ")) {
            rejected(shipment, "UNKNOWN_UNIT_BARCODE", "items[0].unitBarcodes[0]",
                    units(shipment, 1, shelf, bad));
        }
        // surrounding whitespace does not count
        place(worker, shipment, units(shipment, 1, shelf, "  " + open + " ")).andExpect(status().isOk());
        place(worker, shipment, units(shipment, 1, shelf, open)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("UNKNOWN_UNIT_BARCODE"));
        assertThat(stored(shipment, 1)).isEqualTo(1);
    }

    @Test
    void uc010_ac7_ac11_e9_br10_invalidRequests() throws Exception {
        JsonNode shipment = inspected(5, 0, 2, 0);
        String unit = barcodes(shipment, "ACCEPTED").get(0);
        String mugs = lineId(shipment, 0);
        String phones = lineId(shipment, 1);

        invalid(shipment, "items", "{\"items\":[]}");
        invalid(shipment, "items", "{}");
        invalid(shipment, "items[0]", "{\"items\":[null]}");
        invalid(shipment, "items[0].lineId", body(item(UUID.randomUUID().toString(), shelf, "1", null)));
        invalid(shipment, "items[0].locationId", "{\"items\":[{\"lineId\":\"" + mugs + "\",\"quantity\":1}]}");
        invalid(shipment, "items[1].locationId", body(quantity(shipment, 0, shelf, 1),
                quantity(shipment, 0, shelf, 1)));
        invalid(shipment, "items[0].quantity", body(item(mugs, shelf, "0", null)));
        invalid(shipment, "items[0].quantity", body(item(mugs, shelf, "-1", null)));
        invalid(shipment, "items[0].quantity", body(item(mugs, shelf, null, null)));
        invalid(shipment, "items[0].unitBarcodes", body(item(mugs, shelf, "1", "[\"" + unit + "\"]")));
        invalid(shipment, "items[0].unitBarcodes", body(item(phones, shelf, "1", null)));
        invalid(shipment, "items[0].unitBarcodes", body(item(phones, shelf, null, "[]")));
        invalid(shipment, "items[0].unitBarcodes[0]", body(item(phones, shelf, null, "[null]")));
        invalid(shipment, "items[0].quantity", body(item(phones, shelf, "2", "[\"" + unit + "\"]")));
        invalid(shipment, "items[1].unitBarcodes[0]", body(units(shipment, 1, shelf, unit),
                units(shipment, 1, otherShelf, " " + unit)));
        put(worker, shipment, "{\"items\":\"none\"}", UUID.randomUUID().toString())
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));

        // OD-2: the quantity may be sent along if it is the number of barcodes
        place(worker, shipment, item(phones, shelf, "1", "[\"" + unit + "\"]")).andExpect(status().isOk());
    }

    @Test
    void uc010_ac9_e4_br1_e5a_onlyAnInspectedShipmentAndAnOptionalVersion() throws Exception {
        JsonNode received = received(1, 1);
        place(worker, received, quantity(received, 0, shelf, 1)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));

        JsonNode shipment = inspected(2, 0, 1, 0);
        String item = quantity(shipment, 0, shelf, 1);
        put(worker, shipment, "{\"version\":2,\"items\":[" + item + "]}", UUID.randomUUID().toString())
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        put(worker, shipment, "{\"version\":3,\"items\":[" + item + "]}", UUID.randomUUID().toString())
                .andExpect(status().isOk());
        place(worker, shipment, item, units(shipment, 1, shelf, barcodes(shipment, "ACCEPTED").get(0)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
        place(worker, shipment, item).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    void uc010_ac10_a5_e5_aReplayPlacesNothingTwice() throws Exception {
        JsonNode shipment = inspected(2, 0, 1, 0);
        String body = body(quantity(shipment, 0, shelf, 2),
                units(shipment, 1, shelf, barcodes(shipment, "ACCEPTED").get(0)));
        String key = UUID.randomUUID().toString();

        // this put away completes the shipment: the replay still answers 200, not 409
        JsonNode first = read(put(worker, shipment, body, key).andExpect(status().isOk()));
        JsonNode replay = read(put(worker, shipment, body, key).andExpect(status().isOk()));

        assertThat(replay).isEqualTo(first);
        assertThat(count("inbound_put_away")).isEqualTo(1);
        assertThat(outbox(shipment, PUT_AWAY)).hasSize(1);
        assertThat(outbox(shipment, COMPLETED)).hasSize(1);
        assertThat(audit(shipment)).hasSize(1);
        put(worker, shipment, body(quantity(shipment, 0, shelf, 1)), key).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void uc010_ac12_ac13_e1_e2_e3_credentialsRolesScopeAndKey() throws Exception {
        JsonNode shipment = inspected(2, 0, 1, 0);
        String body = body(quantity(shipment, 0, shelf, 1));
        String path = OPS + "/" + id(shipment) + "/put-aways";

        mvc.perform(post(path).contentType("application/json").content(body)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        for (String token : List.of(seller, admin)) {
            put(token, shipment, body, UUID.randomUUID().toString()).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        for (String token : List.of(staffToken("WAREHOUSE_WORKER", UUID.randomUUID()),
                staffToken("WAREHOUSE_MANAGER"))) {
            put(token, shipment, body, UUID.randomUUID().toString()).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        for (UUID unknown : List.of(UUID.randomUUID(), id(draft()))) {
            send(post(OPS + "/" + unknown + "/put-aways")
                    .header(IdempotencyService.HEADER, UUID.randomUUID().toString()), worker, body)
                    .andExpect(status().isNotFound());
        }
        send(post(path), worker, body).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));
        assertThat(count("inbound_put_away")).isZero();
    }

    @Test
    void uc010_e10_br7_withoutTheAuditEntryNothingIsPlaced() throws Exception {
        JsonNode shipment = inspected(2, 0, 1, 0);
        String body = body(quantity(shipment, 0, shelf, 2),
                units(shipment, 1, shelf, barcodes(shipment, "ACCEPTED").get(0)));
        executeAsOwner("""
                CREATE FUNCTION refuse_audit() RETURNS trigger LANGUAGE plpgsql AS
                    $$ BEGIN RAISE EXCEPTION 'no audit'; END $$;
                CREATE TRIGGER refuse_audit BEFORE INSERT ON outbox_event FOR EACH ROW
                    WHEN (NEW.topic = 'audit.events') EXECUTE FUNCTION refuse_audit();
                """);
        try {
            put(worker, shipment, body, UUID.randomUUID().toString()).andExpect(status().isInternalServerError());
        } finally {
            executeAsOwner("DROP TRIGGER refuse_audit ON outbox_event; DROP FUNCTION refuse_audit()");
        }
        send(get(OPS + "/" + id(shipment)), manager, null).andExpect(jsonPath("$.status").value("INSPECTED"))
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.putAways").isEmpty())
                .andExpect(jsonPath("$.lines[0].putAwayQuantity").value(0))
                .andExpect(jsonPath("$.lines[1].units[0].placed").value(false));
        assertThat(outbox(shipment, PUT_AWAY)).isEmpty();
        assertThat(outbox(shipment, COMPLETED)).isEmpty();
    }

    // ---- helpers

    /**
     * Holds the row lock of the shipment until both requests wait for it, so that they really run in parallel.
     * Returns "status code" per request.
     */
    private List<String> atTheSameTime(JsonNode shipment, String firstItem, String secondItem) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<String>> results = new ArrayList<>();
            try (Connection lock = dataSource.getConnection()) {
                lock.setAutoCommit(false);
                try (var statement = lock.prepareStatement("SELECT 1 FROM inbound_shipment WHERE id = ? FOR UPDATE")) {
                    statement.setObject(1, id(shipment));
                    statement.execute();
                    for (String item : List.of(firstItem, secondItem)) {
                        results.add(pool.submit(() -> {
                            var response = place(worker, shipment, item).andReturn().getResponse();
                            return response.getStatus() + " " + (response.getStatus() == 200 ? ""
                                    : json.readTree(response.getContentAsString()).get("code").asString());
                        }));
                    }
                    long deadline = System.nanoTime() + 30_000_000_000L;
                    while (jdbc.sql("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'")
                            .query(Long.class).single() < 2) {
                        assertThat(System.nanoTime()).isLessThan(deadline);
                        Thread.sleep(50);
                    }
                } finally {
                    lock.rollback();
                    lock.setAutoCommit(true);
                }
            }
            return List.of(results.get(0).get(), results.get(1).get());
        }
    }

    private ResultActions place(String token, JsonNode shipment, String... items) throws Exception {
        return put(token, shipment, body(items), UUID.randomUUID().toString());
    }

    private ResultActions put(String token, JsonNode shipment, String body, String key) throws Exception {
        return send(post(OPS + "/" + id(shipment) + "/put-aways").header(IdempotencyService.HEADER, key), token, body);
    }

    private void rejected(JsonNode shipment, String code, String field, String... items) throws Exception {
        long before = count("inbound_put_away");
        place(worker, shipment, items).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value(code)).andExpect(jsonPath("$.errors[0].field").value(field));
        assertThat(count("inbound_put_away")).isEqualTo(before);
    }

    private void invalid(JsonNode shipment, String field, String body) throws Exception {
        put(worker, shipment, body, UUID.randomUUID().toString()).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value(field));
        assertThat(count("inbound_put_away")).isZero();
    }

    private static String body(String... items) {
        return "{\"items\":[" + String.join(",", items) + "]}";
    }

    private static String item(String lineId, UUID location, String quantity, String barcodes) {
        return "{\"lineId\":\"" + lineId + "\",\"locationId\":\"" + location + "\""
                + (quantity == null ? "" : ",\"quantity\":" + quantity)
                + (barcodes == null ? "" : ",\"unitBarcodes\":" + barcodes) + "}";
    }

    private static String quantity(JsonNode shipment, int line, UUID location, int quantity) {
        return item(lineId(shipment, line), location, String.valueOf(quantity), null);
    }

    private static String units(JsonNode shipment, int line, UUID location, String... barcodes) {
        return item(lineId(shipment, line), location, null,
                Arrays.stream(barcodes).map(b -> "\"" + b + "\"").collect(Collectors.joining(",", "[", "]")));
    }

    /**
     * Mugs (QUANTITY) on line 0 and phones (SERIALIZED, with serial numbers) on line 1, version 3. The first
     * {@code mugs} and {@code phones} are accepted, the others rejected.
     */
    private JsonNode inspected(int mugs, int rejectedMugs, int phones, int rejectedPhones) throws Exception {
        JsonNode shipment = received(mugs + rejectedMugs, phones + rejectedPhones);
        List<String> units = new ArrayList<>();
        for (int i = 0; i < phones + rejectedPhones; i++) {
            units.add("{\"outcome\":\"" + (i < phones ? "ACCEPTED" : "REJECTED") + "\",\"manufacturerSerial\":\"SN-"
                    + i + "\"}");
        }
        String body = "{\"version\":2,\"quarantineLocationId\":\"" + quarantine + "\",\"lines\":["
                + inspection(shipment, 0, mugs, rejectedMugs, "") + ","
                + inspection(shipment, 1, phones, rejectedPhones, ",\"units\":[" + String.join(",", units) + "]")
                + "]}";
        return read(send(post(OPS + "/" + id(shipment) + "/inspect")
                .header(IdempotencyService.HEADER, UUID.randomUUID().toString()), worker, body)
                .andExpect(status().isOk()));
    }

    private static String inspection(JsonNode shipment, int line, int accepted, int rejected, String units) {
        return "{\"lineId\":\"" + lineId(shipment, line) + "\",\"acceptedQuantity\":" + accepted
                + ",\"rejectedQuantity\":" + rejected + ",\"rejections\":["
                + (rejected == 0 ? "" : "{\"reasonCode\":\"DAMAGED\",\"quantity\":" + rejected + "}") + "]" + units
                + "}";
    }

    private JsonNode received(int mugs, int phones) throws Exception {
        JsonNode draft = read(create(seller, body(line(mug, mugs) + "," + line(phone, phones), "{}", today()))
                .andExpect(status().isCreated()));
        JsonNode submitted = read(send(post(PATH + "/" + id(draft) + "/submit"), seller,
                "{\"version\":" + draft.get("version").asLong() + "}").andExpect(status().isOk()));
        String lines = "{\"lineId\":\"" + lineId(submitted, 0) + "\",\"receivedQuantity\":" + mugs + "},"
                + "{\"lineId\":\"" + lineId(submitted, 1) + "\",\"receivedQuantity\":" + phones + "}";
        return read(send(post(OPS + "/" + id(submitted) + "/receive")
                        .header(IdempotencyService.HEADER, UUID.randomUUID().toString()), manager,
                "{\"version\":1,\"packagesReceivedCount\":1,\"lines\":[" + lines + "]}").andExpect(status().isOk()));
    }

    private static String lineId(JsonNode shipment, int index) {
        return shipment.at("/lines/" + index + "/id").asString();
    }

    private static List<String> barcodes(JsonNode shipment, String outcome) {
        return shipment.at("/lines/1/units").valueStream().filter(u -> u.get("outcome").asString().equals(outcome))
                .map(u -> u.get("barcode").asString()).toList();
    }

    private static String eventUnit(JsonNode units, int index) {
        JsonNode unit = units.get(index);
        return "{\"unitId\":" + unit.get("unitId") + ",\"barcode\":" + unit.get("barcode")
                + ",\"manufacturerSerial\":" + unit.get("manufacturerSerial") + "}";
    }

    private long stored(JsonNode shipment, int line) {
        return jdbc.sql("SELECT put_away_quantity FROM inbound_shipment_line WHERE id = ?::uuid")
                .param(lineId(shipment, line)).query(Long.class).single();
    }

    private String staffToken(String role, UUID... warehouses) {
        return "Bearer " + TestTokens.token(staffId.toString(), List.of(role), null,
                Arrays.stream(warehouses).map(UUID::toString).toList());
    }

    private List<JsonNode> outbox(JsonNode shipment, String type) {
        return jdbc.sql("SELECT payload FROM outbox_event WHERE message_key = ? AND event_type = ? ORDER BY seq")
                .params(id(shipment).toString(), type).query(String.class).list().stream().map(json::readTree).toList();
    }

    private List<JsonNode> audit(JsonNode shipment) {
        return outbox(shipment, "audit.AuditRecorded.v1").stream().map(e -> e.get("data"))
                .filter(d -> d.get("action").asString().equals("PUT_AWAY_RECORDED")).toList();
    }

    private UUID location(UUID warehouseId, String code, String type, boolean active) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO location_summary (location_id, warehouse_id, code, type, active, source_version)
                VALUES (?, ?, ?, ?, ?, 1)
                """).params(id, warehouseId, code, type, active).update();
        return id;
    }
}
