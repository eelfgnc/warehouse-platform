package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** UC-FULFILLMENT-014: correcting carrier and tracking number of a shipped order. */
class CorrectTrackingIntegrationTest extends ShipTestBase {

    private static final String AUDIT = "ORDER_TRACKING_CORRECTED";

    private final UUID managerId = UUID.randomUUID();

    private String manager() {
        return staff(managerId, "WAREHOUSE_MANAGER", warehouseId);
    }

    /** SHIPPED with DHL / TRK-123, version 4. */
    private Ready shipped() throws Exception {
        Ready order = packed();
        assertThat(ship(order.id(), shipment()).status()).isEqualTo(200);
        return order;
    }

    /** A valid request for a freshly shipped order; tests change the map. */
    private static Map<String, Object> correction() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", 4);
        body.put("carrier", "UPS");
        body.put("trackingNumber", "TRK-999");
        return body;
    }

    private Result correct(String authorization, UUID orderId, String key, Object body) throws Exception {
        var request = post(OPS + "/" + orderId + "/correct-tracking").contentType("application/json")
                .content(body instanceof String raw ? raw : json.writeValueAsString(body));
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        var response = mvc.perform(request).andReturn().getResponse();
        String content = response.getContentAsString();
        return new Result(response.getStatus(), content.isEmpty() ? null : json.readTree(content), null);
    }

    private Result correct(UUID orderId, Object body) throws Exception {
        return correct(manager(), orderId, null, body);
    }

    private long outboxRows(UUID orderId) {
        return jdbc.sql("SELECT count(*) FROM outbox_event WHERE payload->>'subject' = ?")
                .param(orderId.toString()).query(Long.class).single();
    }

    private void assertNotCorrected(UUID orderId) {
        assertThat(row(orderId)).containsEntry("status", "SHIPPED").containsEntry("version", 4L)
                .containsEntry("carrier", "DHL").containsEntry("tracking_number", "TRK-123");
        assertThat(audited(orderId, AUDIT)).isEmpty();
    }

    /** UC-FULFILLMENT-014 AC 1 and 2: new values, version + 1, the audit entry and nothing else in the outbox. */
    @Test
    void aManagerCorrectsAShippedOrder() throws Exception {
        Ready order = shipped();
        Map<String, Object> before = row(order.id());
        long events = outboxRows(order.id());

        Result result = correct(order.id(), correction());

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.body().get("status").asString()).isEqualTo("SHIPPED");
        assertThat(result.body().get("version").asLong()).isEqualTo(5);
        assertThat(result.body().get("carrier").asString()).isEqualTo("UPS");
        assertThat(result.body().get("trackingNumber").asString()).isEqualTo("TRK-999");
        assertThat(result.body().get("shippedBy").asString()).isEqualTo(workerId.toString());
        assertThat(result.body().get("pickList")).isNotEmpty();
        assertThat(row(order.id())).containsEntry("status", "SHIPPED").containsEntry("version", 5L)
                .containsEntry("carrier", "UPS").containsEntry("tracking_number", "TRK-999")
                .containsEntry("updated_by", managerId).containsEntry("shipped_by", workerId)
                .containsEntry("shipped_at", before.get("shipped_at"));

        // AC 2: exactly one new outbox row, and it is the audit entry
        assertThat(outboxRows(order.id())).isEqualTo(events + 1);
        assertThat(published(order.id(), SHIPPED)).hasSize(1);
        assertThat(audited(order.id(), AUDIT)).singleElement().satisfies(entry -> {
            assertThat(entry.get("actorId").asString()).isEqualTo(managerId.toString());
            assertThat(entry.get("actorRoles").toString()).isEqualTo("[\"WAREHOUSE_MANAGER\"]");
            assertThat(entry.get("sellerId").asString()).isEqualTo(sellerId.toString());
            assertThat(entry.get("warehouseId").asString()).isEqualTo(warehouseId.toString());
            assertThat(entry.get("resourceType").asString()).isEqualTo("FULFILLMENT_ORDER");
            assertThat(entry.get("details")).isEqualTo(json.readTree(("{\"orderNumber\":\"%s\","
                    + "\"oldCarrier\":\"DHL\",\"newCarrier\":\"UPS\",\"oldTrackingNumber\":\"TRK-123\","
                    + "\"newTrackingNumber\":\"TRK-999\"}")
                    .formatted(result.body().get("orderNumber").asString())));
        });
    }

    /** AC 3: the seller sees the new values and still no staff data. */
    @Test
    void theSellerSeesTheCorrectedValues() throws Exception {
        Ready order = shipped();
        assertThat(correct(order.id(), correction()).status()).isEqualTo(200);

        JsonNode view = read(seller, "/" + order.id()).body();

        assertThat(view.get("carrier").asString()).isEqualTo("UPS");
        assertThat(view.get("trackingNumber").asString()).isEqualTo("TRK-999");
        assertThat(view.toString()).doesNotContain(managerId.toString(), workerId.toString());
    }

    /** AC 4, A1 and BR-6: the current values, also with surrounding blanks, write nothing. */
    @Test
    void theCurrentValuesChangeNothing() throws Exception {
        Ready order = shipped();
        Map<String, Object> before = row(order.id());
        long events = outboxRows(order.id());
        Map<String, Object> body = correction();
        body.put("carrier", " DHL ");
        body.put("trackingNumber", "\tTRK-123\n");

        Result result = correct(order.id(), body);

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.body().get("version").asLong()).isEqualTo(4);
        assertThat(result.body().get("trackingNumber").asString()).isEqualTo("TRK-123");
        assertThat(row(order.id())).isEqualTo(before);
        assertThat(outboxRows(order.id())).isEqualTo(events);
    }

    /** A3 and BR-3: one value alone may change, also only in its case; each change is audited. */
    @Test
    void anOrderCanBeCorrectedAgain() throws Exception {
        Ready order = shipped();
        Map<String, Object> first = correction();
        first.put("carrier", "DHL");
        assertThat(correct(order.id(), first).status()).isEqualTo(200);
        Map<String, Object> second = correction();
        second.put("version", 5);
        second.put("carrier", "  dhl ");

        assertThat(correct(order.id(), second).status()).isEqualTo(200);

        assertThat(row(order.id())).containsEntry("version", 6L).containsEntry("carrier", "dhl")
                .containsEntry("tracking_number", "TRK-999");
        assertThat(audited(order.id(), AUDIT)).hasSize(2);
    }

    /** AC 5 and E3: before shipping the values are entered with UC-FULFILLMENT-012. */
    @Test
    void aPackedOrderCannotBeCorrected() throws Exception {
        Ready order = packed();
        Map<String, Object> body = correction();
        body.put("version", 3);

        assertProblem(correct(order.id(), body), 409, "INVALID_STATE_TRANSITION");

        assertNotShipped(order.id(), "PACKED", 3);
        assertThat(audited(order.id(), AUDIT)).isEmpty();
    }

    /** AC 7 and E4: a stale version is refused, even with the current values. */
    @Test
    void anOldVersionIsRefused() throws Exception {
        Ready order = shipped();
        Map<String, Object> body = correction();
        body.put("version", 3);
        Map<String, Object> same = new LinkedHashMap<>(shipment());

        assertProblem(correct(order.id(), body), 409, "CONCURRENT_MODIFICATION");
        assertProblem(correct(order.id(), same), 409, "CONCURRENT_MODIFICATION");
        assertNotCorrected(order.id());
    }

    /** E4: two corrections of the same version at the same moment; one is stored. */
    @Test
    void ofTwoCorrectionsAtTheSameMomentOneIsStored() throws Exception {
        Ready order = shipped();
        Map<String, Object> other = correction();
        other.put("trackingNumber", "TRK-777");
        String admin = staff(UUID.randomUUID(), "ADMIN");
        List<Result> results;
        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            Future<Result> first;
            Future<Result> second;
            try (Connection blocker = lock(order.id())) {
                first = threads.submit(() -> correct(order.id(), correction()));
                second = threads.submit(() -> correct(admin, order.id(), null, other));
                await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.sql("""
                        SELECT count(*) FROM pg_stat_activity
                        WHERE datname = current_database() AND wait_event_type = 'Lock'
                        """).query(Integer.class).single() == 2);
                blocker.commit();
            }
            results = List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
        }

        assertThat(results).extracting(Result::status).containsExactlyInAnyOrder(200, 409);
        assertThat(results).filteredOn(r -> r.status() == 409).singleElement()
                .satisfies(r -> assertProblem(r, 409, "CONCURRENT_MODIFICATION"));
        assertThat(row(order.id())).containsEntry("version", 5L).containsEntry("tracking_number",
                results.getFirst().status() == 200 ? "TRK-999" : "TRK-777");
        assertThat(audited(order.id(), AUDIT)).hasSize(1);
    }

    /** AC 8 and E1. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\t\n"})
    void aMissingTrackingNumberIsRefused(String tracking) throws Exception {
        Ready order = shipped();
        Map<String, Object> body = correction();
        body.put("trackingNumber", tracking);

        Result result = correct(order.id(), body);

        assertProblem(result, 422, "TRACKING_NUMBER_REQUIRED");
        assertThat(result.body().get("errors").get(0).get("field").asString()).isEqualTo("trackingNumber");
        assertNotCorrected(order.id());
    }

    /** AC 8 and E2: the field rules of shipping (BR-3). */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "carrier|", "carrier|'   '", "carrier|long", "trackingNumber|long", "carrier|nul", "trackingNumber|nul",
            "version|"})
    void brokenFieldRulesAreRefused(String field, String value) throws Exception {
        Ready order = shipped();
        Map<String, Object> body = correction();
        body.put(field, "long".equals(value) ? "x".repeat(101) : "nul".equals(value) ? "a\u0000b" : value);

        Result result = correct(order.id(), body);

        assertProblem(result, 422, "VALIDATION_FAILED");
        assertThat(result.body().get("errors").get(0).get("field").asString()).isEqualTo(field);
        assertNotCorrected(order.id());
    }

    /** E7. */
    @ParameterizedTest
    @ValueSource(strings = {"{", "{\"version\":\"four\",\"carrier\":\"UPS\",\"trackingNumber\":\"T\"}"})
    void malformedRequestsAreRefused(String body) throws Exception {
        Ready order = shipped();

        assertProblem(correct(order.id(), body), 400, "MALFORMED_REQUEST");
        assertNotCorrected(order.id());
    }

    /** AC 9, A2 and E5: a replay returns the stored answer; the key is not good for another body. */
    @Test
    void aRepeatWithTheSameKeyReturnsTheFirstAnswer() throws Exception {
        Ready order = shipped();
        String key = UUID.randomUUID().toString();
        Result first = correct(manager(), order.id(), key, correction());
        Map<String, Object> other = correction();
        other.put("trackingNumber", "OTHER");

        Result repeat = correct(manager(), order.id(), key, correction());

        assertThat(first.status()).isEqualTo(200);
        assertThat(repeat.status()).isEqualTo(200);
        assertThat(repeat.body()).isEqualTo(first.body());
        assertProblem(correct(manager(), order.id(), key, other), 422, "IDEMPOTENCY_KEY_REUSED");
        assertThat(row(order.id())).containsEntry("version", 5L);
        assertThat(audited(order.id(), AUDIT)).hasSize(1);
    }

    /** AC 10, 11 and 12, E6 and E8. */
    @Test
    void onlyAManagerOfTheWarehouseOrAnAdminCorrects() throws Exception {
        Ready order = shipped();
        String elsewhere = staff(UUID.randomUUID(), "WAREHOUSE_MANAGER", UUID.randomUUID());

        assertThat(correct(null, order.id(), null, correction()).status()).isEqualTo(401);
        assertThat(correct("Bearer nonsense", order.id(), null, correction()).status()).isEqualTo(401);
        assertProblem(correct(worker, order.id(), null, correction()), 403, "ACCESS_DENIED");
        assertProblem(correct(seller, order.id(), null, correction()), 403, "ACCESS_DENIED");
        assertProblem(correct(seller, order.id(), null, Map.of()), 403, "ACCESS_DENIED");
        assertProblem(correct(elsewhere, order.id(), null, correction()), 404, "RESOURCE_NOT_FOUND");
        assertProblem(correct(UUID.randomUUID(), correction()), 404, "RESOURCE_NOT_FOUND");
        assertNotCorrected(order.id());

        String admin = staff(UUID.randomUUID(), "ADMIN");
        assertThat(correct(admin, order.id(), null, correction()).status()).isEqualTo(200);
    }

    private static Connection lock(UUID orderId) throws SQLException {
        Connection connection = openConnection();
        connection.setAutoCommit(false);
        try (PreparedStatement statement =
                     connection.prepareStatement("SELECT id FROM fulfillment_order WHERE id = ? FOR UPDATE")) {
            statement.setObject(1, orderId);
            statement.executeQuery();
        }
        return connection;
    }
}
