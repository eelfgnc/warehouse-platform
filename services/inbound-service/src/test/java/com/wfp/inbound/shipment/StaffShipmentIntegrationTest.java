package com.wfp.inbound.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inbound.support.TestTokens;
import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/**
 * UC-INBOUND-005 (staff cancellation) and 007 (staff view). A test name starts with the use case, then criterion (ac),
 * flow (a, e) or rule (br).
 */
class StaffShipmentIntegrationTest extends ShipmentTestBase {

    private static final String OPS = "/api/v1/ops/inbound-shipments";
    private static final String NOTE = "SECRET-NOTE dock 7 says the truck broke down";

    private final UUID staffId = UUID.randomUUID();
    private UUID otherWarehouse;
    private String worker;
    private String manager;

    @BeforeEach
    void staff() {
        otherWarehouse = warehouse("Elsewhere", false, true, "2026-01-01T00:00:00Z");
        worker = staffToken("WAREHOUSE_WORKER", warehouse);
        manager = staffToken("WAREHOUSE_MANAGER", warehouse);
    }

    // ---- UC-INBOUND-007

    @Test
    void uc007_ac1_br1_staffSeeOnlyTheirWarehouses() throws Exception {
        JsonNode here = submitted();
        JsonNode there = submitted();
        move(there, otherWarehouse);

        for (String token : List.of(worker, manager)) {
            assertThat(numbers(token, "")).containsExactly(number(here));
            assertThat(numbers(token, "warehouseId=" + warehouse)).containsExactly(number(here));
            list(token, "warehouseId=" + otherWarehouse, sellerId).andExpect(status().isOk())
                    .andExpect(jsonPath("$.content").isEmpty()).andExpect(jsonPath("$.page.totalElements").value(0));
            send(get(OPS + "/" + id(there)), token, null).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        String both = staffToken("WAREHOUSE_WORKER", warehouse, otherWarehouse);
        assertThat(numbers(both, "")).containsExactlyInAnyOrder(number(here), number(there));
    }

    @Test
    void uc007_ac2_e3_withoutWarehousesNothingIsVisible() throws Exception {
        JsonNode shipment = submitted();
        for (List<String> claim : java.util.Arrays.asList(List.<String>of(), null)) {
            String nobody = "Bearer " + TestTokens.token(staffId.toString(), List.of("WAREHOUSE_WORKER"), null, claim);
            list(nobody, "", sellerId).andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty());
            send(get(OPS + "/" + id(shipment)), nobody, null).andExpect(status().isNotFound());
        }
    }

    @Test
    void uc007_ac3_a2_adminSeesAllWarehousesAndMayFilter() throws Exception {
        JsonNode here = submitted();
        JsonNode there = submitted();
        move(there, otherWarehouse);
        // ADMIN wins over another role and needs no claim
        String both = "Bearer " + TestTokens.token(staffId.toString(), List.of("ADMIN", "WAREHOUSE_WORKER"), null, null);

        assertThat(numbers(admin, "")).containsExactlyInAnyOrder(number(here), number(there));
        assertThat(numbers(both, "warehouseId=" + otherWarehouse)).containsExactly(number(there));
        send(get(OPS + "/" + id(there)), admin, null).andExpect(status().isOk());
        list(admin, "", UUID.randomUUID()).andExpect(jsonPath("$.content").isEmpty());
    }

    @Test
    void uc007_mainFlow_listItem() throws Exception {
        JsonNode shipment = submit(read(create(seller,
                body(line(mug, 10) + "," + line(phone, 2), "{}", today()))));

        JsonNode item = read(list(worker, "", sellerId)).at("/content/0");

        assertThat(item.get("id").asString()).isEqualTo(id(shipment).toString());
        assertThat(item.get("sellerId").asString()).isEqualTo(sellerId.toString());
        assertThat(item.get("warehouseId").asString()).isEqualTo(warehouse.toString());
        assertThat(item.get("warehouseCode").asString()).isEqualTo("WH1");
        assertThat(item.get("status").asString()).isEqualTo("SUBMITTED");
        assertThat(item.get("expectedArrivalDate").asString()).isEqualTo(today().toString());
        assertThat(item.get("lineCount").asInt()).isEqualTo(2);
        assertThat(item.get("totalExpectedQuantity").asInt()).isEqualTo(12);
        assertThat(item.get("version").asLong()).isEqualTo(1);
        assertThat(item.has("hasDiscrepancy")).isFalse();
    }

    @Test
    void uc007_br3_filtersAndSorting() throws Exception {
        LocalDate day = today();
        JsonNode late = submitted(day.plusDays(5));
        JsonNode early = submitted(day.plusDays(1));
        JsonNode middle = submitted(day.plusDays(3));
        setReceived(middle);

        assertThat(numbers(worker, "")).containsExactly(number(early), number(middle), number(late));
        assertThat(numbers(worker, "sort=expectedArrivalDate,desc"))
                .containsExactly(number(late), number(middle), number(early));
        assertThat(numbers(worker, "sort=createdAt,asc")).containsExactly(number(late), number(early), number(middle));
        assertThat(numbers(worker, "sort=shipmentNumber,desc"))
                .containsExactly(number(middle), number(early), number(late));
        assertThat(numbers(worker, "status=SUBMITTED")).containsExactly(number(early), number(late));
        assertThat(numbers(worker, "status=SUBMITTED&status=RECEIVED")).hasSize(3);
        assertThat(numbers(worker, "status=")).hasSize(3);
        // from is inclusive, to is exclusive
        assertThat(numbers(worker, "expectedArrivalFrom=" + day.plusDays(3) + "&expectedArrivalTo=" + day.plusDays(5)))
                .containsExactly(number(middle));
        assertThat(numbers(worker, "q=" + number(late).toLowerCase())).containsExactly(number(late));
        assertThat(numbers(worker, "q=%25")).isEmpty();
        list(worker, "size=2&page=1", sellerId).andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.page.totalElements").value(3));
    }

    @ParameterizedTest
    @ValueSource(strings = {"status=LOST", "warehouseId=abc", "sellerId=abc", "expectedArrivalFrom=tomorrow",
            "expectedArrivalTo=%2B10000-01-01", "size=101", "size=0", "page=-1", "sort=sellerId,asc",
            "sort=createdAt,up", "q=%00"})
    void uc007_e4_invalidQueryParameters(String query) throws Exception {
        send(get(URI.create(OPS + "?" + query)), worker, null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void uc007_ac6_a3_br5_draftsDoNotExistForStaff_alsoCancelledOnes() throws Exception {
        JsonNode draft = draft();
        JsonNode cancelledDraft = draft();
        sellerCancel(cancelledDraft, "").andExpect(status().isOk());

        for (String token : List.of(worker, manager, admin)) {
            for (String query : List.of("", "status=DRAFT", "status=CANCELLED")) {
                list(token, query, sellerId).andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty());
            }
            for (JsonNode hidden : List.of(draft, cancelledDraft)) {
                send(get(OPS + "/" + id(hidden)), token, null).andExpect(status().isNotFound())
                        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
            }
        }
        send(get(OPS + "/" + UUID.randomUUID()), admin, null).andExpect(status().isNotFound());
        send(get(OPS + "/abc"), admin, null).andExpect(status().isBadRequest());
    }

    @Test
    void uc007_ac4_br2_detailWithWarehouseQuarantineAndActors() throws Exception {
        JsonNode shipment = submitted();
        JsonNode detail = read(send(get(OPS + "/" + id(shipment)), worker, null).andExpect(status().isOk()));
        assertThat(detail.get("sellerId").asString()).isEqualTo(sellerId.toString());
        assertThat(detail.get("warehouseId").asString()).isEqualTo(warehouse.toString());
        assertThat(detail.get("warehouseCode").asString()).isEqualTo("WH1");
        assertThat(detail.get("warehouseName").asString()).isEqualTo("Main");
        assertThat(detail.has("quarantineLocationId")).isFalse();
        for (String field : List.of("shipmentNumber", "status", "expectedArrivalDate", "shipTo", "packages",
                "createdAt", "submittedAt", "version")) {
            assertThat(detail.get(field)).as(field).isEqualTo(shipment.get(field));
        }
        assertThat(detail.at("/lines/0/id")).isEqualTo(shipment.at("/lines/0/id"));
        assertThat(detail.at("/lines/0").has("remainingPutAwayQuantity")).isFalse();

        // inspection has no endpoint yet, so its result is written directly
        UUID location = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO location_summary (location_id, warehouse_id, code, type, active, source_version)
                VALUES (?, ?, 'Q-01', 'QUARANTINE', false, 1)
                """).params(location, warehouse).update();
        UUID receiver = UUID.randomUUID();
        UUID inspector = UUID.randomUUID();
        UUID completer = UUID.randomUUID();
        setReceived(shipment);
        jdbc.sql("""
                UPDATE inbound_shipment SET status = 'COMPLETED', quarantine_location_id = ?, received_by_user_id = ?,
                    inspected_at = now(), inspected_by_user_id = ?, completed_at = now(), completed_by_user_id = ?
                WHERE id = ?
                """).params(location, receiver, inspector, completer, id(shipment)).update();
        jdbc.sql("""
                UPDATE inbound_shipment_line SET received_quantity = 5, accepted_quantity = 4, rejected_quantity = 1,
                    put_away_quantity = 1 WHERE shipment_id = ?
                """).param(id(shipment)).update();

        send(get(OPS + "/" + id(shipment)), manager, null)
                .andExpect(jsonPath("$.quarantineLocationId").value(location.toString()))
                .andExpect(jsonPath("$.quarantineLocationCode").value("Q-01"))
                .andExpect(jsonPath("$.receivedByUserId").value(receiver.toString()))
                .andExpect(jsonPath("$.inspectedByUserId").value(inspector.toString()))
                .andExpect(jsonPath("$.completedByUserId").value(completer.toString()))
                .andExpect(jsonPath("$.lines[0].remainingPutAwayQuantity").value(3));
        // and the seller still sees none of it
        assertThat(sellerView(shipment)).doesNotContain("warehouse", "quarantine", "Q-01", receiver.toString(),
                inspector.toString(), completer.toString());
    }

    @Test
    void uc007_ac5_ac8_e1_e2_credentialsAndRoles() throws Exception {
        JsonNode shipment = submitted();
        for (String path : List.of(OPS, OPS + "/" + id(shipment))) {
            send(get(path), seller, null).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            mvc.perform(get(path)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
    }

    // ---- UC-INBOUND-005

    @Test
    void uc005_ac1_ac7_ac8_aManagerCancelsAndTheNoteStaysWithTheStaff() throws Exception {
        JsonNode shipment = submitted();
        JsonNode cancelled = read(cancel(manager, shipment, "NOT_ARRIVED", " " + NOTE + " ")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelledFromStatus").value("SUBMITTED"))
                .andExpect(jsonPath("$.cancelReasonCode").value("NOT_ARRIVED"))
                .andExpect(jsonPath("$.cancelNote").value(NOTE))
                .andExpect(jsonPath("$.cancelledByUserId").value(staffId.toString()))
                .andExpect(jsonPath("$.cancelledAt").isNotEmpty())
                .andExpect(jsonPath("$.cancelReason").doesNotExist())
                .andExpect(jsonPath("$.version").value(2)));

        // staff views show the note
        assertThat(read(send(get(OPS + "/" + id(shipment)), worker, null))).isEqualTo(cancelled);

        // seller views do not
        String view = sellerView(shipment);
        assertThat(view).contains("\"cancelReasonCode\":\"NOT_ARRIVED\"").doesNotContain("SECRET-NOTE", "cancelNote");
        for (String body : List.of(
                send(get(PATH), seller, null).andReturn().getResponse().getContentAsString(),
                send(get(PATH + "/" + id(shipment)), admin, null).andReturn().getResponse().getContentAsString(),
                send(get(PATH), admin, null).andReturn().getResponse().getContentAsString(),
                sellerCancel(shipment, "").andExpect(status().isConflict()).andReturn().getResponse()
                        .getContentAsString())) {
            assertThat(body).doesNotContain("SECRET-NOTE", "cancelNote");
        }

        // the event carries the code, never the note
        List<JsonNode> events = outbox(shipment, "inbound.InboundShipmentCancelled.v1");
        assertThat(events).hasSize(1);
        JsonNode data = events.getFirst().get("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("shipmentId", "shipmentNumber", "sellerId",
                "warehouseId", "previousStatus", "reasonCode", "cancelledByUserId", "cancelledAt");
        assertThat(data.get("previousStatus").asString()).isEqualTo("SUBMITTED");
        assertThat(data.get("reasonCode").asString()).isEqualTo("NOT_ARRIVED");
        assertThat(data.get("cancelledByUserId").asString()).isEqualTo(staffId.toString());
        assertThat(data.get("cancelledAt")).isEqualTo(cancelled.get("cancelledAt"));
        // of everything published about the shipment, only the audit entry knows the note
        assertThat(jdbc.sql("SELECT topic FROM outbox_event WHERE message_key = ? AND payload::text LIKE '%SECRET-NOTE%'")
                .param(id(shipment).toString()).query(String.class).list()).containsExactly("audit.events");

        JsonNode audit = cancelAudit(shipment);
        assertThat(audit.get("actorId").asString()).isEqualTo(staffId.toString());
        assertThat(audit.get("actorRoles").toString()).isEqualTo("[\"WAREHOUSE_MANAGER\"]");
        assertThat(audit.get("sellerId").asString()).isEqualTo(sellerId.toString());
        assertThat(audit.get("warehouseId").asString()).isEqualTo(warehouse.toString());
        assertThat(audit.get("details")).isEqualTo(json.readTree("{\"shipmentNumber\":\"" + number(shipment)
                + "\",\"previousStatus\":\"SUBMITTED\",\"reasonCode\":\"NOT_ARRIVED\",\"note\":\"" + NOTE + "\"}"));
    }

    @Test
    void uc005_ac2_anAdminWithoutWarehousesCancels_noteIsOptional() throws Exception {
        JsonNode shipment = submitted();
        move(shipment, otherWarehouse);
        cancel(admin, shipment, "OTHER", "  ").andExpect(status().isOk()).andExpect(jsonPath("$.cancelNote").doesNotExist());
        assertThat(cancelAudit(shipment).get("details").has("note")).isFalse();
    }

    @Test
    void uc005_ac3_ac4_scopeAndRoles() throws Exception {
        JsonNode shipment = submitted();
        for (String outsider : List.of(staffToken("WAREHOUSE_MANAGER", otherWarehouse), staffToken("WAREHOUSE_MANAGER"))) {
            cancel(outsider, shipment, "OTHER", null).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        for (String other : List.of(worker, seller)) {
            cancel(other, shipment, "OTHER", null).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        mvc.perform(post(OPS + "/" + id(shipment) + "/cancel")).andExpect(status().isUnauthorized());
        assertStillSubmitted(shipment);
    }

    @Test
    void uc005_ac5_e3_draftsAreNotFound() throws Exception {
        JsonNode draft = draft();
        JsonNode cancelledDraft = read(sellerCancel(draft(), ""));
        for (JsonNode hidden : List.of(draft, cancelledDraft)) {
            cancel(admin, hidden, "OTHER", null).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
    }

    @Test
    void uc005_ac5_e4_br3_onlySubmittedCanBeCancelled() throws Exception {
        JsonNode received = submitted();
        setReceived(received);
        JsonNode cancelled = submitted();
        cancel(manager, cancelled, "OTHER", null).andExpect(status().isOk());

        for (JsonNode shipment : List.of(received, cancelled)) {
            cancel(manager, shipment, "OTHER", null).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        }
        assertThat(outbox(received, "inbound.InboundShipmentCancelled.v1")).isEmpty();
        assertThat(outbox(cancelled, "inbound.InboundShipmentCancelled.v1")).hasSize(1);
    }

    @Test
    void uc005_ac6_e5_e6_theBodyIsChecked() throws Exception {
        JsonNode shipment = submitted();
        rejected(shipment, "{\"version\":1}", "reasonCode");
        rejected(shipment, "{\"version\":1,\"reasonCode\":null}", "reasonCode");
        rejected(shipment, "{\"version\":1,\"reasonCode\":\"LOST\"}", "reasonCode");
        rejected(shipment, "{\"reasonCode\":\"OTHER\"}", "version");
        rejected(shipment, "{\"version\":1,\"reasonCode\":\"OTHER\",\"note\":\"" + "x".repeat(1001) + "\"}", "note");
        rejected(shipment, "{\"version\":1,\"reasonCode\":\"OTHER\",\"note\":\"a\\u0000\"}", "note");
        rejected(shipment, "{\"version\":1,\"reasonCode\":\"OTHER\",\"reason\":\"too late\"}", "reason");
        cancelBody(manager, shipment, "{\"version\":1,\"reasonCode\":2}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        cancelBody(manager, shipment, "{\"version\":0,\"reasonCode\":\"OTHER\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        assertStillSubmitted(shipment);
        cancel(manager, shipment, "DAMAGED_IN_TRANSIT", "x".repeat(1000)).andExpect(status().isOk());
    }

    @Test
    void uc005_ac8_withoutTheAuditEntryNothingIsCancelled() throws Exception {
        JsonNode shipment = submitted();
        executeAsOwner("""
                CREATE FUNCTION refuse_audit() RETURNS trigger LANGUAGE plpgsql AS
                    $$ BEGIN RAISE EXCEPTION 'no audit'; END $$;
                CREATE TRIGGER refuse_audit BEFORE INSERT ON outbox_event FOR EACH ROW
                    WHEN (NEW.topic = 'audit.events') EXECUTE FUNCTION refuse_audit();
                """);
        try {
            cancel(manager, shipment, "OTHER", null).andExpect(status().isInternalServerError());
        } finally {
            executeAsOwner("DROP TRIGGER refuse_audit ON outbox_event; DROP FUNCTION refuse_audit()");
        }
        assertStillSubmitted(shipment);
    }

    @Test
    void uc005_br4_ofSellerAndStaffCancellingAtTheSameTimeOneWins() throws Exception {
        JsonNode shipment = submitted();
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Integer> answers = new ArrayList<>();
            for (var answer : pool.invokeAll(List.<Callable<Integer>>of(
                    () -> sellerCancel(shipment, "").andReturn().getResponse().getStatus(),
                    () -> cancel(manager, shipment, "OTHER", null).andReturn().getResponse().getStatus()))) {
                answers.add(answer.get());
            }
            assertThat(answers).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(outbox(shipment, "inbound.InboundShipmentCancelled.v1")).hasSize(1);
    }

    @Test
    void uc007_aSellerCancellationIsShownWithTheSellersText() throws Exception {
        JsonNode shipment = submitted();
        sellerCancel(shipment, ",\"reason\":\"Sold out\"").andExpect(status().isOk());
        send(get(OPS + "/" + id(shipment)), worker, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelReason").value("Sold out"))
                .andExpect(jsonPath("$.cancelledByUserId").value(userId.toString()))
                .andExpect(jsonPath("$.cancelReasonCode").doesNotExist());
    }

    // ---- helpers

    private String staffToken(String role, UUID... warehouses) {
        return "Bearer " + TestTokens.token(staffId.toString(), List.of(role), null,
                java.util.Arrays.stream(warehouses).map(UUID::toString).toList());
    }

    private JsonNode submitted() throws Exception {
        return submit(draft());
    }

    private JsonNode submitted(LocalDate arrival) throws Exception {
        return submit(read(create(seller, body(line(mug, 1), "{}", arrival))));
    }

    private JsonNode submit(JsonNode draft) throws Exception {
        return read(send(post(PATH + "/" + id(draft) + "/submit"), seller,
                "{\"version\":" + draft.get("version").asLong() + "}").andExpect(status().isOk()));
    }

    private ResultActions sellerCancel(JsonNode shipment, String more) throws Exception {
        return send(post(PATH + "/" + id(shipment) + "/cancel"), seller,
                "{\"version\":" + shipment.get("version").asLong() + more + "}");
    }

    private ResultActions cancel(String token, JsonNode shipment, String code, String note) throws Exception {
        return cancelBody(token, shipment, "{\"version\":" + shipment.get("version").asLong() + ",\"reasonCode\":\""
                + code + "\"" + (note == null ? "" : ",\"note\":\"" + note + "\"") + "}");
    }

    private ResultActions cancelBody(String token, JsonNode shipment, String body) throws Exception {
        return send(post(OPS + "/" + id(shipment) + "/cancel"), token, body);
    }

    private void rejected(JsonNode shipment, String body, String field) throws Exception {
        cancelBody(manager, shipment, body).andExpect(field(field));
    }

    private void assertStillSubmitted(JsonNode shipment) throws Exception {
        send(get(OPS + "/" + id(shipment)), admin, null).andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.version").value(1));
        assertThat(outbox(shipment, "inbound.InboundShipmentCancelled.v1")).isEmpty();
    }

    /** Only the shipments of this test's seller: the database is shared between tests. */
    private ResultActions list(String token, String query, UUID seller) throws Exception {
        return send(get(URI.create(OPS + "?sellerId=" + seller + (query.isEmpty() ? "" : "&" + query))), token, null);
    }

    private List<String> numbers(String token, String query) throws Exception {
        return read(list(token, query, sellerId).andExpect(status().isOk())).get("content").valueStream()
                .map(ShipmentTestBase::number).toList();
    }

    private String sellerView(JsonNode shipment) throws Exception {
        return send(get(PATH + "/" + id(shipment)), seller, null).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
    }

    private void move(JsonNode shipment, UUID warehouseId) {
        jdbc.sql("UPDATE inbound_shipment SET warehouse_id = ? WHERE id = ?").params(warehouseId, id(shipment)).update();
    }

    private void setReceived(JsonNode shipment) {
        jdbc.sql("""
                UPDATE inbound_shipment SET status = 'RECEIVED', received_at = now(), packages_received_count = 1,
                    has_discrepancy = false WHERE id = ?
                """).param(id(shipment)).update();
    }

    private List<JsonNode> outbox(JsonNode shipment, String type) {
        return jdbc.sql("SELECT payload FROM outbox_event WHERE message_key = ? AND event_type = ?")
                .params(id(shipment).toString(), type).query(String.class).list().stream().map(json::readTree).toList();
    }

    private JsonNode cancelAudit(JsonNode shipment) {
        List<JsonNode> entries = outbox(shipment, "audit.AuditRecorded.v1").stream().map(e -> e.get("data"))
                .filter(d -> d.get("action").asString().equals("INBOUND_SHIPMENT_CANCELLED")).toList();
        assertThat(entries).hasSize(1);
        return entries.getFirst();
    }
}
