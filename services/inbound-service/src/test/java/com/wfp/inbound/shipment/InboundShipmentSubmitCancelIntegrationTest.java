package com.wfp.inbound.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inbound.support.TestTokens;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** UC-INBOUND-003 and 004. A test name starts with the use case, then criterion (ac), flow (a, e) or rule (br). */
class InboundShipmentSubmitCancelIntegrationTest extends ShipmentTestBase {

    @Test
    void uc003_ac1_ac2_submitWritesOneEventAndOneAudit() throws Exception {
        JsonNode draft = read(create(seller, body(line(mug, 10) + "," + line(phone, 2),
                "{\"carrier\":\"DHL\",\"trackingNumber\":\"T1\"},{}", today())));

        JsonNode submitted = read(submit(draft).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.submittedAt").isNotEmpty()));
        assertThat(read(send(get(PATH + "/" + id(draft)), seller, null))).isEqualTo(submitted);

        assertThat(user(draft, "submitted_by_user_id")).isEqualTo(userId);

        JsonNode event = onlyEvent(draft, "inbound.InboundShipmentSubmitted.v1", "inbound.inbound-shipment.events");
        assertThat(event.get("sellerid").asString()).isEqualTo(sellerId.toString());
        assertThat(event.get("subject").asString()).isEqualTo(id(draft).toString());
        JsonNode data = event.get("data");
        assertCommonFields(data, draft, warehouse);
        assertThat(data.get("expectedArrivalDate").asString()).isEqualTo(today().toString());
        assertThat(data.get("submittedAt")).isEqualTo(submitted.get("submittedAt"));
        assertThat(data.get("packageCount").asInt()).isEqualTo(2);
        assertThat(data.at("/packages/0/packageId")).isEqualTo(submitted.at("/packages/0/id"));
        assertThat(data.at("/packages/0/trackingNumber").asString()).isEqualTo("T1");
        assertThat(data.at("/packages/1").has("carrier")).isFalse();
        assertThat(data.at("/lines/1/lineId")).isEqualTo(submitted.at("/lines/1/id"));
        assertThat(data.at("/lines/1/productId").asString()).isEqualTo(phone.toString());
        assertThat(data.at("/lines/1/sku").asString()).isEqualTo("PHONE");
        assertThat(data.at("/lines/1/trackingMode").asString()).isEqualTo("SERIALIZED");
        assertThat(data.at("/lines/1/expectedQuantity").asInt()).isEqualTo(2);

        JsonNode audit = onlyAudit(draft, "INBOUND_SHIPMENT_SUBMITTED");
        assertThat(audit.get("details")).isEqualTo(json.readTree("{\"shipmentNumber\":\"" + number(draft)
                + "\",\"lineCount\":2,\"packageCount\":2,\"expectedArrivalDate\":\"" + today() + "\"}"));
    }

    @Test
    void uc003_ac3_br4_theTrackingModeOfTheSubmitCounts() throws Exception {
        JsonNode draft = draft();
        jdbc.sql("UPDATE product_summary SET tracking_mode = 'SERIALIZED', sku = 'NEW' WHERE product_id = ?").param(mug).update();
        submit(draft).andExpect(jsonPath("$.lines[0].trackingMode").value("SERIALIZED"))
                .andExpect(jsonPath("$.lines[0].sku").value("NEW"));
        assertThat(onlyEvent(draft, "inbound.InboundShipmentSubmitted.v1", "inbound.inbound-shipment.events")
                .at("/data/lines/0/trackingMode").asString()).isEqualTo("SERIALIZED");

        jdbc.sql("UPDATE product_summary SET tracking_mode = 'QUANTITY' WHERE product_id = ?").param(mug).update();
        send(get(PATH + "/" + id(draft)), seller, null).andExpect(jsonPath("$.lines[0].trackingMode").value("SERIALIZED"));
    }

    @Test
    void uc003_aLineCanBecomeTooLargeWhenTheProductIsNowSerialized() throws Exception {
        JsonNode draft = read(create(seller, body(line(mug, 2001), "{}", today())));
        jdbc.sql("UPDATE product_summary SET tracking_mode = 'SERIALIZED' WHERE product_id = ?").param(mug).update();
        expectRejected(draft, submit(draft), "TOO_MANY_UNITS", "lines[0].expectedQuantity");
    }

    @Test
    void uc003_ac4_e6_e7_anIncompleteDraftIsRejected() throws Exception {
        JsonNode noDate = read(create(seller, body(line(mug, 1), "{}", null)));
        expectRejected(noDate, submit(noDate), "EXPECTED_ARRIVAL_DATE_REQUIRED", "expectedArrivalDate");
        JsonNode noLines = read(create(seller, body("", "{}", today())));
        expectRejected(noLines, submit(noLines), "VALIDATION_FAILED", "lines");
        JsonNode noPackages = read(create(seller, body(line(mug, 1), "", today())));
        expectRejected(noPackages, submit(noPackages), "VALIDATION_FAILED", "packages");
    }

    @Test
    void uc003_ac5_e8_e9_productsAreCheckedAgain() throws Exception {
        JsonNode draft = draft();
        jdbc.sql("UPDATE product_summary SET active = false WHERE product_id = ?").param(mug).update();
        expectRejected(draft, submit(draft), "PRODUCT_INACTIVE", "lines[0].productId");
        jdbc.sql("DELETE FROM product_summary WHERE product_id = ?").param(mug).update();
        expectRejected(draft, submit(draft), "PRODUCT_NOT_FOUND", "lines[0].productId");
    }

    @Test
    void uc003_ac6_e7a_theDateOfADraftCanPass() throws Exception {
        JsonNode draft = draft();
        jdbc.sql("UPDATE inbound_shipment SET expected_arrival_date = ? WHERE id = ?")
                .params(today().minusDays(1), id(draft)).update();
        expectRejected(draft, submit(draft), "VALIDATION_FAILED", "expectedArrivalDate");
    }

    /** The two zones are 25 hours apart, so their dates always differ. */
    @Test
    void uc003_br2_todayIsTheDateAtTheDefaultWarehouse() throws Exception {
        JsonNode draft = draft();
        LocalDate todayAtDefault = LocalDate.now(ZoneId.of("Pacific/Pago_Pago"));
        jdbc.sql("UPDATE warehouse_summary SET default_for_inbound = false").update();
        UUID other = warehouse("Other", true, true, "2026-06-01T00:00:00Z");
        jdbc.sql("UPDATE warehouse_summary SET time_zone = 'Pacific/Pago_Pago' WHERE warehouse_id = ?").param(other).update();
        // already past at the assigned warehouse, but not at the default one
        jdbc.sql("UPDATE inbound_shipment SET expected_arrival_date = ? WHERE id = ?")
                .params(todayAtDefault, id(draft)).update();
        submit(draft).andExpect(status().isOk()).andExpect(jsonPath("$.shipTo.line1").value("Street 1"));
    }

    @Test
    void uc003_ac7_a1_anInactiveWarehouseIsReplaced() throws Exception {
        JsonNode draft = draft();
        jdbc.sql("UPDATE warehouse_summary SET active = false").update();
        UUID other = warehouse("Other", true, true, "2026-06-01T00:00:00Z");
        submit(draft).andExpect(status().isOk()).andExpect(jsonPath("$.shipTo.line1").value("Other"));
        assertCommonFields(onlyEvent(draft, "inbound.InboundShipmentSubmitted.v1", "inbound.inbound-shipment.events")
                .get("data"), draft, other);
        assertThat(onlyAudit(draft, "INBOUND_SHIPMENT_SUBMITTED").get("warehouseId").asString()).isEqualTo(other.toString());
    }

    @Test
    void uc003_a2_anActiveWarehouseStaysAlsoWhenItIsNoLongerTheDefault() throws Exception {
        JsonNode draft = draft();
        jdbc.sql("UPDATE warehouse_summary SET default_for_inbound = false, address_line1 = 'Moved'").update();
        warehouse("Other", true, true, "2026-06-01T00:00:00Z");
        submit(draft).andExpect(status().isOk()).andExpect(jsonPath("$.shipTo.line1").value("Moved"));
    }

    @Test
    void uc003_ac8_e10_withoutAnyReceivingWarehouse() throws Exception {
        JsonNode draft = draft();
        jdbc.sql("UPDATE warehouse_summary SET active = false").update();
        submit(draft).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("NO_RECEIVING_WAREHOUSE"));
        assertUnchanged(draft);
    }

    @Test
    void uc003_ac9_ac10_onlyACurrentDraftCanBeSubmitted() throws Exception {
        JsonNode draft = draft();
        JsonNode edited = read(update(draft, line(mug, 5), "{}", today()));
        submit(draft).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        JsonNode submitted = read(submit(edited).andExpect(status().isOk()));
        submit(submitted).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        update(submitted, line(mug, 6), "{}", today()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        action(draft, "submit", seller, "{}").andExpect(field("version"));
    }

    @Test
    void uc004_ac1_ac2_cancelsADraft() throws Exception {
        JsonNode draft = draft();
        JsonNode cancelled = read(cancel(draft, ",\"reason\":\" Sold out \"").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.cancelReason").value("Sold out"))
                .andExpect(jsonPath("$.cancelReasonCode").doesNotExist()));
        assertThat(jdbc.sql("SELECT cancelled_from_status FROM inbound_shipment WHERE id = ?").param(id(draft))
                .query(String.class).single()).isEqualTo("DRAFT");
        assertThat(user(draft, "cancelled_by_user_id")).isEqualTo(userId);

        JsonNode data = onlyEvent(draft, "inbound.InboundShipmentCancelled.v1", "inbound.inbound-shipment.events").get("data");
        assertCommonFields(data, draft, warehouse);
        assertThat(data.get("previousStatus").asString()).isEqualTo("DRAFT");
        assertThat(data.get("reason").asString()).isEqualTo("Sold out");
        assertThat(data.has("reasonCode")).isFalse();
        assertThat(data.get("cancelledByUserId").asString()).isEqualTo(userId.toString());
        assertThat(data.get("cancelledAt")).isEqualTo(cancelled.get("cancelledAt"));
        assertThat(onlyAudit(draft, "INBOUND_SHIPMENT_CANCELLED").get("details")).isEqualTo(json.readTree(
                "{\"shipmentNumber\":\"" + number(draft) + "\",\"previousStatus\":\"DRAFT\",\"reason\":\"Sold out\"}"));
    }

    @Test
    void uc004_ac1_ac5_cancelsASubmittedShipmentWithoutAReason() throws Exception {
        JsonNode submitted = read(submit(draft()));
        cancel(submitted, "").andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.submittedAt").isNotEmpty());
        JsonNode data = onlyEvent(submitted, "inbound.InboundShipmentCancelled.v1", "inbound.inbound-shipment.events").get("data");
        assertThat(data.get("previousStatus").asString()).isEqualTo("SUBMITTED");
        assertThat(data.has("reason")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"RECEIVED", "CANCELLED"})
    void uc004_ac3_tooLateToCancel(String status) throws Exception {
        JsonNode draft = draft();
        setStatus(id(draft), status);
        cancel(draft, "").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        assertThat(events(draft)).isZero();
    }

    @Test
    void uc004_ac4_ac5_versionAndReasonAreChecked() throws Exception {
        JsonNode draft = draft();
        cancel(draft, ",\"reason\":\"" + "x".repeat(1001) + "\"").andExpect(field("reason"));
        action(draft, "cancel", seller, "{}").andExpect(field("version"));
        action(draft, "cancel", seller, "{\"version\":7}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        assertUnchanged(draft);
        cancel(draft, ",\"reason\":\"" + "x".repeat(1000) + "\"").andExpect(status().isOk());
    }

    @Test
    void uc004_br4_ofSubmitAndCancelAtTheSameTimeOneWins() throws Exception {
        JsonNode draft = draft();
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Integer> answers = new ArrayList<>();
            for (var answer : pool.invokeAll(List.<Callable<Integer>>of(
                    () -> submit(draft).andReturn().getResponse().getStatus(),
                    () -> cancel(draft, "").andReturn().getResponse().getStatus()))) {
                answers.add(answer.get());
            }
            assertThat(answers).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(events(draft)).isEqualTo(2); // one event and its audit entry
    }

    @ParameterizedTest
    @ValueSource(strings = {"submit", "cancel"})
    void rolesTenancyAndCredentials(String action) throws Exception {
        JsonNode draft = draft();
        String version = "{\"version\":0}";
        action(draft, action, token(UUID.randomUUID(), UUID.randomUUID()), version).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        for (String role : List.of("ADMIN", "WAREHOUSE_MANAGER", "WAREHOUSE_WORKER")) {
            action(draft, action, TestTokens.bearer(role), version).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        mvc.perform(post(PATH + "/" + id(draft) + "/" + action)).andExpect(status().isUnauthorized());
        assertUnchanged(draft);
    }

    // ---- helpers

    private ResultActions submit(JsonNode shipment) throws Exception {
        return action(shipment, "submit", seller, "{\"version\":" + shipment.get("version").asLong() + "}");
    }

    private ResultActions cancel(JsonNode shipment, String more) throws Exception {
        return action(shipment, "cancel", seller, "{\"version\":" + shipment.get("version").asLong() + more + "}");
    }

    private ResultActions action(JsonNode shipment, String action, String token, String body) throws Exception {
        return send(post(PATH + "/" + id(shipment) + "/" + action), token, body);
    }

    private void expectRejected(JsonNode draft, ResultActions result, String code, String field) throws Exception {
        result.andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.errors[0].field").value(field));
        assertUnchanged(draft);
    }

    private void assertUnchanged(JsonNode draft) throws Exception {
        send(get(PATH + "/" + id(draft)), seller, null).andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.version").value(draft.get("version").asLong()));
        assertThat(events(draft)).isZero();
    }

    private UUID user(JsonNode shipment, String column) {
        return jdbc.sql("SELECT " + column + " FROM inbound_shipment WHERE id = ?").param(id(shipment))
                .query(UUID.class).single();
    }

    private long events(JsonNode shipment) {
        return jdbc.sql("SELECT count(*) FROM outbox_event WHERE message_key = ?").param(id(shipment).toString())
                .query(Long.class).single();
    }

    private JsonNode onlyEvent(JsonNode shipment, String type, String topic) {
        String payload = jdbc.sql("SELECT payload FROM outbox_event WHERE message_key = ? AND event_type = ? AND topic = ?")
                .params(id(shipment).toString(), type, topic).query(String.class).single();
        return json.readTree(payload);
    }

    private JsonNode onlyAudit(JsonNode shipment, String action) {
        List<JsonNode> entries = jdbc.sql("SELECT payload FROM outbox_event WHERE message_key = ? AND topic = 'audit.events'")
                .param(id(shipment).toString()).query(String.class).list().stream().map(json::readTree) // list(): a stream() keeps the connection
                .map(e -> e.get("data")).filter(d -> d.get("action").asString().equals(action)).toList();
        assertThat(entries).hasSize(1);
        JsonNode audit = entries.getFirst();
        assertThat(audit.get("actorId").asString()).isEqualTo(userId.toString());
        assertThat(audit.get("actorRoles").toString()).isEqualTo("[\"SELLER\"]");
        assertThat(audit.get("sellerId").asString()).isEqualTo(sellerId.toString());
        assertThat(audit.get("resourceType").asString()).isEqualTo("INBOUND_SHIPMENT");
        assertThat(audit.has("warehouseId")).isTrue();
        return audit;
    }

    private void assertCommonFields(JsonNode data, JsonNode shipment, UUID warehouseId) {
        assertThat(data.get("shipmentId").asString()).isEqualTo(id(shipment).toString());
        assertThat(data.get("shipmentNumber").asString()).isEqualTo(number(shipment));
        assertThat(data.get("sellerId").asString()).isEqualTo(sellerId.toString());
        assertThat(data.get("warehouseId").asString()).isEqualTo(warehouseId.toString());
    }
}
