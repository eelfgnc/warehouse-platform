package com.wfp.inbound.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inbound.common.idempotency.IdempotencyService;
import com.wfp.inbound.support.TestTokens;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * UC-INBOUND-008 (record receipt). A test name starts with the use case, then criterion (ac), flow (a, e), rule (br) or
 * open decision (od).
 */
class ReceiveShipmentIntegrationTest extends ShipmentTestBase {

    private static final String OPS = "/api/v1/ops/inbound-shipments";
    private static final String RECEIVED = "inbound.InboundShipmentReceived.v1";
    private static final String CANCELLED = "inbound.InboundShipmentCancelled.v1";

    private final UUID staffId = UUID.randomUUID();
    private String worker;
    private String manager;

    @Autowired PlatformTransactionManager transactions;

    @BeforeEach
    void staff() {
        worker = staffToken("WAREHOUSE_WORKER", warehouse);
        manager = staffToken("WAREHOUSE_MANAGER", warehouse);
    }

    // ac10, br7: inbound-service knows no task, so this worker is nobody's assignee
    @Test
    void uc008_ac1_ac3_ac10_br7_a1_a2_aWorkerRecordsTheReceipt() throws Exception {
        JsonNode shipment = submitted();
        String first = shipment.at("/packages/0/id").asString();
        String second = shipment.at("/packages/1/id").asString();
        String body = body(1, lines(shipment, 8, 2), 1,
                flags(first, "\"DAMAGED_PACKAGING\"") + "," + flags(second, "\"NOT_ARRIVED\",\"DAMAGED_PACKAGING\""));

        JsonNode received = read(receive(worker, shipment, body).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.receivedByUserId").value(staffId.toString()))
                .andExpect(jsonPath("$.receivedAt").isNotEmpty())
                .andExpect(jsonPath("$.hasDiscrepancy").value(true))
                .andExpect(jsonPath("$.packagesReceivedCount").value(1))
                .andExpect(jsonPath("$.lines[0].receivedQuantity").value(8))
                .andExpect(jsonPath("$.lines[1].receivedQuantity").value(2)));
        assertThat(received.at("/packages/0/receiptFlags").toString()).isEqualTo("[\"DAMAGED_PACKAGING\"]");
        assertThat(received.at("/packages/1/receiptFlags").toString())
                .isEqualTo("[\"NOT_ARRIVED\",\"DAMAGED_PACKAGING\"]");

        // what was answered is what was stored
        assertThat(read(send(get(OPS + "/" + id(shipment)), worker, null))).isEqualTo(received);

        List<JsonNode> events = outbox(shipment, RECEIVED);
        assertThat(events).hasSize(1);
        assertThat(events.getFirst().get("subject").asString()).isEqualTo(id(shipment).toString());
        assertThat(events.getFirst().get("sellerid").asString()).isEqualTo(sellerId.toString());
        JsonNode data = events.getFirst().get("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("shipmentId", "shipmentNumber", "sellerId",
                "warehouseId", "lines", "hasDiscrepancy", "packagesReceivedCount", "packageFlags",
                "receivedByUserId", "receivedAt");
        assertThat(data.get("lines")).hasSize(2);
        assertThat(data.at("/lines/0")).isEqualTo(json.readTree("{\"lineId\":\"" + lineId(shipment, 0)
                + "\",\"productId\":\"" + mug + "\",\"sku\":\"MUG\",\"expectedQuantity\":10,\"receivedQuantity\":8}"));
        assertThat(data.get("hasDiscrepancy").asBoolean()).isTrue();
        assertThat(data.get("packagesReceivedCount").asInt()).isEqualTo(1);
        assertThat(data.get("packageFlags")).isEqualTo(json.readTree(
                "[" + flags(first, "\"DAMAGED_PACKAGING\"") + ","
                        + flags(second, "\"NOT_ARRIVED\",\"DAMAGED_PACKAGING\"") + "]"));
        assertThat(data.get("receivedByUserId").asString()).isEqualTo(staffId.toString());
        assertThat(data.get("receivedAt")).isEqualTo(received.get("receivedAt"));

        List<JsonNode> audit = audit(shipment);
        assertThat(audit).hasSize(1);
        JsonNode entry = audit.getFirst();
        assertThat(entry.get("actorId").asString()).isEqualTo(staffId.toString());
        assertThat(entry.get("actorRoles").toString()).isEqualTo("[\"WAREHOUSE_WORKER\"]");
        assertThat(entry.get("sellerId").asString()).isEqualTo(sellerId.toString());
        assertThat(entry.get("warehouseId").asString()).isEqualTo(warehouse.toString());
        assertThat(entry.get("details")).isEqualTo(json.readTree("{\"shipmentNumber\":\"" + number(shipment)
                + "\",\"hasDiscrepancy\":true,\"packagesReceivedCount\":1,\"lines\":["
                + "{\"sku\":\"MUG\",\"expectedQuantity\":10,\"receivedQuantity\":8},"
                + "{\"sku\":\"PHONE\",\"expectedQuantity\":2,\"receivedQuantity\":2}]}"));

        // the seller sees the differences, but no warehouse and no staff
        String view = send(get(PATH + "/" + id(shipment)), seller, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.hasDiscrepancy").value(true))
                .andExpect(jsonPath("$.packagesReceivedCount").value(1))
                .andExpect(jsonPath("$.lines[0].expectedQuantity").value(10))
                .andExpect(jsonPath("$.lines[0].receivedQuantity").value(8))
                .andExpect(jsonPath("$.packages[1].receiptFlags[0]").value("NOT_ARRIVED"))
                .andReturn().getResponse().getContentAsString();
        assertThat(view).doesNotContain("warehouse", "receivedByUserId", staffId.toString(), warehouse.toString());
    }

    @Test
    void uc008_ac2_a2_br3_aDifferingPackageCountAloneIsNoDiscrepancy() throws Exception {
        JsonNode shipment = submitted();
        // od1: the count and the flags are not compared
        receive(manager, shipment, body(1, lines(shipment, 10, 2), 7,
                flags(shipment.at("/packages/0/id").asString(), "\"NOT_ARRIVED\"")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.hasDiscrepancy").value(false))
                .andExpect(jsonPath("$.packagesReceivedCount").value(7));
        assertThat(outbox(shipment, RECEIVED).getFirst().at("/data/hasDiscrepancy").asBoolean()).isFalse();
    }

    @Test
    void uc008_ac2_a1_br2_overDeliveryIsADiscrepancy_noFlagsNoFlagField() throws Exception {
        JsonNode shipment = submitted();
        receive(worker, shipment, "{\"version\":1,\"packagesReceivedCount\":2,\"lines\":[" + lines(shipment, 11, 2)
                + "]}").andExpect(status().isOk()).andExpect(jsonPath("$.hasDiscrepancy").value(true))
                .andExpect(jsonPath("$.packages[0].receiptFlags").isEmpty());
        assertThat(outbox(shipment, RECEIVED).getFirst().get("data").has("packageFlags")).isFalse();
    }

    @Test
    void uc008_a3_od2_nothingArrivedIsAReceiptToo() throws Exception {
        JsonNode shipment = submitted();
        receive(worker, shipment, body(1, lines(shipment, 0, 0), 0, "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RECEIVED")).andExpect(jsonPath("$.hasDiscrepancy").value(true));
    }

    @Test
    void uc008_br5_limitsOfAQuantity() throws Exception {
        JsonNode shipment = submitted();
        receive(worker, shipment, body(1, lines(shipment, 100_000, 2_000), 0, "")).andExpect(status().isOk());
    }

    @Test
    void uc008_ac4_ac11_e7_everyLineExactlyOnce() throws Exception {
        JsonNode shipment = submitted();
        String mugLine = line(lineId(shipment, 0), 1);
        String phoneLine = line(lineId(shipment, 1), 1);

        rejected(shipment, body(1, mugLine, 1, ""), "VALIDATION_FAILED", "lines");
        rejected(shipment, body(1, "", 1, ""), "VALIDATION_FAILED", "lines");
        rejected(shipment, body(1, mugLine + "," + mugLine, 1, ""), "VALIDATION_FAILED", "lines[1].lineId");
        rejected(shipment, body(1, mugLine + "," + phoneLine + "," + line(UUID.randomUUID().toString(), 1), 1, ""),
                "VALIDATION_FAILED", "lines[2].lineId");
        assertStillSubmitted(shipment);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "100001", "null"})
    void uc008_ac4_ac11_e8_quantityOutOfRange(String quantity) throws Exception {
        JsonNode shipment = submitted();
        rejected(shipment, body(1, line(lineId(shipment, 0), 1) + ",{\"lineId\":\"" + lineId(shipment, 1)
                + "\",\"receivedQuantity\":" + quantity + "}", 1, ""), "VALIDATION_FAILED", "lines[1].receivedQuantity");
        assertStillSubmitted(shipment);
    }

    @Test
    void uc008_ac5_e9_br5_moreThan2000SerializedUnits() throws Exception {
        JsonNode shipment = submitted();
        rejected(shipment, body(1, lines(shipment, 2_001, 2_001), 1, ""), "TOO_MANY_UNITS",
                "lines[1].receivedQuantity");
        assertStillSubmitted(shipment);
    }

    @Test
    void uc008_ac6_ac11_e8_e10_br6_theRestOfTheBodyIsChecked() throws Exception {
        JsonNode shipment = submitted();
        String lines = lines(shipment, 10, 2);
        String box = shipment.at("/packages/0/id").asString();

        rejected(shipment, body(1, lines, -1, ""), "VALIDATION_FAILED", "packagesReceivedCount");
        rejected(shipment, "{\"version\":1,\"lines\":[" + lines + "]}", "VALIDATION_FAILED", "packagesReceivedCount");
        rejected(shipment, "{\"packagesReceivedCount\":1,\"lines\":[" + lines + "]}", "VALIDATION_FAILED", "version");
        rejected(shipment, "{\"version\":1,\"packagesReceivedCount\":1}", "VALIDATION_FAILED", "lines");
        rejected(shipment, body(1, lines, 1, flags(box, "\"LOST\"")), "VALIDATION_FAILED",
                "packageFlags[0].flags[0]");
        rejected(shipment, body(1, lines, 1, flags(box, "\"NOT_ARRIVED\",\"NOT_ARRIVED\"")), "VALIDATION_FAILED",
                "packageFlags[0].flags");
        rejected(shipment, body(1, lines, 1, flags(UUID.randomUUID().toString(), "\"NOT_ARRIVED\"")),
                "VALIDATION_FAILED", "packageFlags[0].packageId");
        rejected(shipment, body(1, lines, 1, flags(box, "\"NOT_ARRIVED\"") + "," + flags(box, "")),
                "VALIDATION_FAILED", "packageFlags[1].packageId");
        for (String malformed : List.of("{", body(1, lines, 1, flags(box, "1")))) {
            receive(worker, shipment, malformed).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        }
        assertStillSubmitted(shipment);
    }

    @Test
    void uc008_ac7_e4_e5_br1_onlyASubmittedShipmentInItsCurrentVersion() throws Exception {
        JsonNode shipment = submitted();
        receive(worker, shipment, body(0, lines(shipment, 10, 2), 1, "")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        assertStillSubmitted(shipment);

        receive(worker, shipment, good(shipment)).andExpect(status().isOk());
        JsonNode cancelled = submitted();
        cancel(cancelled).andExpect(status().isOk());
        for (JsonNode done : List.of(shipment, cancelled)) {
            receive(worker, done, body(2, lines(done, 1, 1), 1, "")).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        }
        // and the other way round
        cancel(shipment).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        sellerCancel(shipment).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        assertThat(outbox(shipment, RECEIVED)).hasSize(1);
        assertThat(outbox(cancelled, RECEIVED)).isEmpty();
    }

    @Test
    void uc008_ac7_e3_draftsUnknownAndForeignShipmentsAreNotFound() throws Exception {
        JsonNode draft = draft();
        JsonNode shipment = submitted();
        String outsider = staffToken("WAREHOUSE_WORKER", UUID.randomUUID());
        for (ResultActions result : List.of(
                receive(worker, draft, body(0, line(draft.at("/lines/0/id").asString(), 1), 1, "")),
                receive(outsider, shipment, good(shipment)),
                receive(staffToken("WAREHOUSE_MANAGER"), shipment, good(shipment)),
                send(post(OPS + "/" + UUID.randomUUID() + "/receive")
                        .header(IdempotencyService.HEADER, UUID.randomUUID().toString()), worker, good(shipment)))) {
            result.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        assertStillSubmitted(shipment);
    }

    @Test
    void uc008_ac12_e1_e2_credentialsAndRoles() throws Exception {
        JsonNode shipment = submitted();
        for (String token : List.of(seller, admin)) {
            receive(token, shipment, good(shipment)).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        mvc.perform(post(OPS + "/" + id(shipment) + "/receive")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        send(post(OPS + "/" + id(shipment) + "/receive"), "Bearer nonsense", good(shipment))
                .andExpect(status().isUnauthorized());
        assertStillSubmitted(shipment);
    }

    @Test
    void uc008_e6_theIdempotencyKeyIsRequired() throws Exception {
        JsonNode shipment = submitted();
        send(post(OPS + "/" + id(shipment) + "/receive"), worker, good(shipment)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));
        receive(worker, shipment, good(shipment), "abc").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));
        assertStillSubmitted(shipment);
    }

    @Test
    void uc008_ac9_a4_e6_aReplayReturnsTheStoredResponse() throws Exception {
        JsonNode shipment = submitted();
        JsonNode other = submitted();
        String key = UUID.randomUUID().toString();
        String body = good(shipment);

        JsonNode first = read(receive(worker, shipment, body, key).andExpect(status().isOk()));
        JsonNode replay = read(receive(worker, shipment, body, key).andExpect(status().isOk()));

        assertThat(replay).isEqualTo(first);
        assertThat(outbox(shipment, RECEIVED)).hasSize(1);
        assertThat(audit(shipment)).hasSize(1);
        receive(worker, shipment, body(1, lines(shipment, 9, 2), 1, ""), key)
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        receive(worker, other, body, key).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertStillSubmitted(other);
    }

    @Test
    void uc008_e6_aRefusedRequestDoesNotUseUpItsKey() throws Exception {
        JsonNode shipment = submitted();
        String key = UUID.randomUUID().toString();
        receive(worker, shipment, body(1, "", 1, ""), key).andExpect(status().isUnprocessableContent());
        receive(worker, shipment, good(shipment), key).andExpect(status().isOk());
    }

    @Test
    void uc008_ac3_withoutTheAuditEntryNothingIsReceived() throws Exception {
        JsonNode shipment = submitted();
        String key = UUID.randomUUID().toString();
        executeAsOwner("""
                CREATE FUNCTION refuse_audit() RETURNS trigger LANGUAGE plpgsql AS
                    $$ BEGIN RAISE EXCEPTION 'no audit'; END $$;
                CREATE TRIGGER refuse_audit BEFORE INSERT ON outbox_event FOR EACH ROW
                    WHEN (NEW.topic = 'audit.events') EXECUTE FUNCTION refuse_audit();
                """);
        try {
            receive(worker, shipment, good(shipment), key).andExpect(status().isInternalServerError());
        } finally {
            executeAsOwner("DROP TRIGGER refuse_audit ON outbox_event; DROP FUNCTION refuse_audit()");
        }
        assertStillSubmitted(shipment);
        receive(worker, shipment, good(shipment), key).andExpect(status().isOk());
    }

    @Test
    void uc008_ac8_br8_ofTwoReceiptsAtTheSameTimeOneWins() throws Exception {
        JsonNode shipment = submitted();

        List<MvcResult> answers = queued(shipment,
                () -> receive(worker, shipment, good(shipment)).andReturn(),
                () -> receive(manager, shipment, body(1, lines(shipment, 3, 1), 1, "")).andReturn());

        assertThat(answers).extracting(a -> a.getResponse().getStatus()).containsExactly(200, 409);
        assertThat(outbox(shipment, RECEIVED)).hasSize(1);
        assertThat(audit(shipment)).hasSize(1);
        send(get(OPS + "/" + id(shipment)), worker, null).andExpect(jsonPath("$.lines[0].receivedQuantity").value(10));
    }

    @Test
    void uc008_e6_theSameKeyWhileTheFirstRequestRunsIsInProgress() throws Exception {
        JsonNode shipment = submitted();
        String key = UUID.randomUUID().toString();
        String body = good(shipment);
        try (var pool = Executors.newSingleThreadExecutor()) {
            Future<MvcResult> first = new TransactionTemplate(transactions).execute(tx -> {
                lockRow(shipment);
                Future<MvcResult> running = pool.submit(() -> receive(worker, shipment, body, key).andReturn());
                awaitWaiting(1);
                try {
                    receive(worker, shipment, body, key).andExpect(status().isConflict())
                            .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_IN_PROGRESS"));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return running;
            });
            assertThat(first.get().getResponse().getStatus()).isEqualTo(200);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void uc008_br8_aReceiptAgainstAStaffCancellation(boolean receiptFirst) throws Exception {
        assertFirstWins(receiptFirst, this::cancel);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void uc008_br8_aReceiptAgainstASellerCancellation(boolean receiptFirst) throws Exception {
        assertFirstWins(receiptFirst, this::sellerCancel);
    }

    // ---- helpers

    private interface Cancellation {
        ResultActions cancel(JsonNode shipment) throws Exception;
    }

    private void assertFirstWins(boolean receiptFirst, Cancellation cancellation) throws Exception {
        JsonNode shipment = submitted();
        Callable<MvcResult> receipt = () -> receive(worker, shipment, good(shipment)).andReturn();
        Callable<MvcResult> cancel = () -> cancellation.cancel(shipment).andReturn();

        List<MvcResult> answers = receiptFirst ? queued(shipment, receipt, cancel) : queued(shipment, cancel, receipt);

        assertThat(answers).extracting(a -> a.getResponse().getStatus()).containsExactly(200, 409);
        assertThat(json.readTree(answers.get(1).getResponse().getContentAsString()).get("code").asString())
                .isEqualTo("INVALID_STATE_TRANSITION");
        assertThat(outbox(shipment, RECEIVED)).hasSize(receiptFirst ? 1 : 0);
        assertThat(outbox(shipment, CANCELLED)).hasSize(receiptFirst ? 0 : 1);
    }

    /**
     * Holds the row of the shipment until both requests wait for it, in the given order, so they really overlap and
     * PostgreSQL serves them first come, first served.
     */
    private List<MvcResult> queued(JsonNode shipment, Callable<MvcResult> first, Callable<MvcResult> second)
            throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<MvcResult>> running = new ArrayList<>();
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                lockRow(shipment);
                running.add(pool.submit(first));
                awaitWaiting(1);
                running.add(pool.submit(second));
                awaitWaiting(2);
            });
            return List.of(running.get(0).get(), running.get(1).get());
        }
    }

    private void lockRow(JsonNode shipment) {
        jdbc.sql("SELECT id FROM inbound_shipment WHERE id = ? FOR UPDATE").param(id(shipment))
                .query(UUID.class).single();
    }

    /** pg_locks is live; pg_stat_activity would be frozen inside the transaction that holds the row. */
    private void awaitWaiting(int requests) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (jdbc.sql("SELECT count(*) FROM pg_locks WHERE NOT granted").query(Long.class).single() < requests) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("The requests did not wait for the row lock");
            }
            Thread.onSpinWait();
        }
    }

    private ResultActions receive(String token, JsonNode shipment, String body) throws Exception {
        return receive(token, shipment, body, UUID.randomUUID().toString());
    }

    private ResultActions receive(String token, JsonNode shipment, String body, String key) throws Exception {
        return send(post(OPS + "/" + id(shipment) + "/receive").header(IdempotencyService.HEADER, key), token, body);
    }

    private ResultActions cancel(JsonNode shipment) throws Exception {
        return send(post(OPS + "/" + id(shipment) + "/cancel"), manager, "{\"version\":1,\"reasonCode\":\"OTHER\"}");
    }

    private ResultActions sellerCancel(JsonNode shipment) throws Exception {
        return send(post(PATH + "/" + id(shipment) + "/cancel"), seller, "{\"version\":1}");
    }

    private void rejected(JsonNode shipment, String body, String code, String field) throws Exception {
        receive(worker, shipment, body).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value(code)).andExpect(jsonPath("$.errors[0].field").value(field));
    }

    private void assertStillSubmitted(JsonNode shipment) throws Exception {
        send(get(OPS + "/" + id(shipment)), manager, null).andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.lines[0].receivedQuantity").doesNotExist())
                .andExpect(jsonPath("$.packages[0].receiptFlags").isEmpty());
        assertThat(outbox(shipment, RECEIVED)).isEmpty();
        assertThat(audit(shipment)).isEmpty();
    }

    /** Ten mugs and two phones in two packages, version 1. */
    private JsonNode submitted() throws Exception {
        JsonNode draft = read(create(seller, body(line(mug, 10) + "," + line(phone, 2), "{},{}", today()))
                .andExpect(status().isCreated()));
        return read(send(post(PATH + "/" + id(draft) + "/submit"), seller,
                "{\"version\":" + draft.get("version").asLong() + "}").andExpect(status().isOk()));
    }

    private static String good(JsonNode shipment) {
        return body(1, lines(shipment, 10, 2), 2, "");
    }

    private static String lineId(JsonNode shipment, int index) {
        return shipment.at("/lines/" + index + "/id").asString();
    }

    private static String lines(JsonNode shipment, int mugs, int phones) {
        return line(lineId(shipment, 0), mugs) + "," + line(lineId(shipment, 1), phones);
    }

    private static String line(String lineId, int quantity) {
        return "{\"lineId\":\"" + lineId + "\",\"receivedQuantity\":" + quantity + "}";
    }

    private static String flags(String packageId, String flags) {
        return "{\"packageId\":\"" + packageId + "\",\"flags\":[" + flags + "]}";
    }

    private static String body(long version, String lines, int packages, String packageFlags) {
        return "{\"version\":" + version + ",\"lines\":[" + lines + "],\"packagesReceivedCount\":" + packages
                + ",\"packageFlags\":[" + packageFlags + "]}";
    }

    private String staffToken(String role, UUID... warehouses) {
        return "Bearer " + TestTokens.token(staffId.toString(), List.of(role), null,
                java.util.Arrays.stream(warehouses).map(UUID::toString).toList());
    }

    private List<JsonNode> outbox(JsonNode shipment, String type) {
        return jdbc.sql("SELECT payload FROM outbox_event WHERE message_key = ? AND event_type = ?")
                .params(id(shipment).toString(), type).query(String.class).list().stream().map(json::readTree).toList();
    }

    private List<JsonNode> audit(JsonNode shipment) {
        return outbox(shipment, "audit.AuditRecorded.v1").stream().map(e -> e.get("data"))
                .filter(d -> d.get("action").asString().equals("INBOUND_RECEIPT_RECORDED")).toList();
    }
}
