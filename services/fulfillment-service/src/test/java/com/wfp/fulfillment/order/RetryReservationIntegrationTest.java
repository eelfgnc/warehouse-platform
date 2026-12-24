package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.fulfillment.support.InventoryStub;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** UC-FULFILLMENT-004. */
class RetryReservationIntegrationTest extends ReservationTestBase {

    /** Criterion 1 and BR-4, BR-5; the payload is what inventory's consumer reads (PR #281). */
    @Test
    void retryStartsTheSecondAttempt() throws Exception {
        Placed order = onHold();
        InventoryStub.reset();

        Result result = retry(seller, order.id(), 1);

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.body().get("status").asString()).isEqualTo("AWAITING_RESERVATION");
        assertThat(result.body().get("version").asLong()).isEqualTo(2);
        assertThat(result.body().propertyNames()).doesNotContain("holdReason", "holdShortages", "heldAt",
                "reservationAttempts");
        var row = row(order.id());
        assertThat(row).containsEntry("reservation_attempts", 2).containsEntry("updated_by", userId)
                .containsEntry("version", 2L);
        assertThat(row.get("hold_reason")).isNull();
        assertThat(row.get("hold_shortages")).isNull();
        assertThat(row.get("held_at")).isNull();

        // the pre-check is repeated with the caller's token and the order's seller ID
        assertThat(InventoryStub.calls()).singleElement().satisfies(call -> {
            assertThat(call.authorization()).isEqualTo(seller);
            var body = json.readTree(call.body());
            assertThat(body.get("sellerId").asString()).isEqualTo(sellerId.toString());
            assertThat(body.get("recipientCountry").asString()).isEqualTo("US");
            assertThat(body.get("lines").get(0).get("quantity").asInt()).isEqualTo(2);
        });

        var created = published(order.id(), "fulfillment.FulfillmentOrderCreated.v1").getFirst().get("data");
        assertThat(published(order.id(), RETRIED)).singleElement().satisfies(event -> {
            assertThat(event.get("sellerid").asString()).isEqualTo(sellerId.toString());
            var data = (tools.jackson.databind.node.ObjectNode) event.get("data").deepCopy();
            assertThat(data.remove("attempt").asInt()).isEqualTo(2);
            assertThat(data.remove("retriedByUserId").asString()).isEqualTo(userId.toString());
            assertThat(data.remove("retriedAt").asString()).isNotBlank();
            assertThat(data).isEqualTo(created);
        });
        assertThat(audited(order.id(), "RESERVATION_RETRIED")).singleElement().satisfies(audit -> {
            assertThat(audit.get("actorId").asString()).isEqualTo(userId.toString());
            assertThat(audit.has("warehouseId")).isFalse();
            assertThat(audit.get("details").get("attempt").asInt()).isEqualTo(2);
        });
    }

    @Test
    void eachFurtherRetryCountsUp() throws Exception {
        Placed order = onHold();
        assertThat(retry(seller, order.id(), 1).status()).isEqualTo(200);
        listener.onReservationEvent(envelope(UUID.randomUUID(), FAILED, order.id(), failed(order)));
        assertThat(retry(seller, order.id(), 3).status()).isEqualTo(200);

        assertThat(published(order.id(), RETRIED)).extracting(e -> e.get("data").get("attempt").asInt())
                .containsExactly(2, 3);
    }

    /** Criterion 2, E2 and BR-3. */
    @Test
    void stillShortLeavesTheOrderOnHold() throws Exception {
        Placed order = onHold();
        shortInventory(order.productId());

        Result result = retry(seller, order.id(), 1);

        assertProblem(result, 422, "INSUFFICIENT_STOCK");
        assertThat(result.body().get("errors").get(0).get("field").asString()).isEqualTo("lines[0].quantity");
        assertUnchanged(order.id());
    }

    /** Criterion 3, E1: every status but ON_HOLD, return-to-seller orders included. */
    @ParameterizedTest
    @ValueSource(strings = {"AWAITING_RESERVATION", "READY_FOR_PICKING", "RETURN_TO_SELLER", "CANCELLED"})
    void onlyAnOrderOnHoldCanBeRetried(String state) throws Exception {
        Placed order = placed(2);
        if (!state.equals("AWAITING_RESERVATION")) {
            listener.onReservationEvent(envelope(UUID.randomUUID(), RESERVED, order.id(), reserved(order)));
        }
        if (state.equals("RETURN_TO_SELLER")) {
            jdbc.sql("""
                    UPDATE fulfillment_order SET order_type = 'RETURN_TO_SELLER', order_number =
                        replace(order_number, 'FO-', 'RS-'), quarantine_lot_id = ?, reservation_id = NULL,
                        external_order_reference = NULL, sales_channel = NULL
                    WHERE id = ?
                    """).params(UUID.randomUUID(), order.id()).update();
        } else if (state.equals("CANCELLED")) {
            jdbc.sql("""
                    UPDATE fulfillment_order SET status = 'CANCELLED', cancelled_from_status = 'READY_FOR_PICKING',
                        cancelled_at = now(), cancelled_by = ?, cancelled_by_role = 'SELLER'
                    WHERE id = ?
                    """).params(userId, order.id()).update();
        }
        InventoryStub.reset();

        assertProblem(retry(seller, order.id(), version(order.id())), 409, "ORDER_NOT_ON_HOLD");
        assertThat(InventoryStub.calls()).isEmpty();
        assertThat(published(order.id(), RETRIED)).isEmpty();
    }

    /** Criterion 4, E3. */
    @Test
    void anInactiveProductStopsTheRetryBeforeInventory() throws Exception {
        Placed order = onHold();
        jdbc.sql("UPDATE product_summary SET active = false WHERE product_id = ?").param(order.productId()).update();
        InventoryStub.reset();

        Result result = retry(seller, order.id(), 1);

        assertProblem(result, 422, "PRODUCT_INACTIVE");
        assertThat(result.body().get("errors").get(0).get("field").asString()).isEqualTo("lines[0].productId");
        assertThat(InventoryStub.calls()).isEmpty();
        assertUnchanged(order.id());
    }

    /** E4. */
    @Test
    void inventoryUnavailableChangesNothingAndTheKeyStaysFree() throws Exception {
        Placed order = onHold();
        String key = UUID.randomUUID().toString();
        InventoryStub.answer(500, "{}");

        assertProblem(retry(seller, order.id(), "{\"version\":1}", key), 503, "SERVICE_UNAVAILABLE");
        assertUnchanged(order.id());

        InventoryStub.reset();
        assertThat(retry(seller, order.id(), "{\"version\":1}", key).status()).isEqualTo(200);
    }

    /** A2: a replay with the same key answers with the stored response and starts no attempt. */
    @Test
    void aReplayWithTheSameKeyStartsNoSecondAttempt() throws Exception {
        Placed order = onHold();
        String key = UUID.randomUUID().toString();

        Result first = retry(seller, order.id(), "{\"version\":1}", key);
        Result second = retry(seller, order.id(), "{\"version\":1}", key);

        assertThat(second.status()).isEqualTo(200);
        assertThat(second.body()).isEqualTo(first.body());
        assertThat(published(order.id(), RETRIED)).hasSize(1);
        assertProblem(retry(seller, order.id(), "{\"version\":2}", key), 422, "IDEMPOTENCY_KEY_REUSED");
    }

    /** E5, E6 and TL-1. */
    @Test
    void theVersionIsRequiredAndMustBeCurrent() throws Exception {
        Placed order = onHold();

        assertProblem(retry(seller, order.id(), 0), 409, "CONCURRENT_MODIFICATION");
        assertProblem(retry(seller, order.id(), "{}", null), 422, "VALIDATION_FAILED");
        assertProblem(retry(seller, order.id(), "{\"version\":", null), 400, "MALFORMED_REQUEST");
        assertProblem(retry(seller, order.id(), "{\"version\":1}", "not-a-uuid"), 400, "VALIDATION_FAILED");
        assertUnchanged(order.id());
    }

    /** Criteria 5 and 7, A1, E7, E8. */
    @Test
    void onlyTheOwnerAndAnAdminMayRetry() throws Exception {
        Placed order = onHold();
        UUID admin = UUID.randomUUID();

        assertProblem(retry(null, order.id(), 1), 401, "UNAUTHENTICATED");
        for (String role : List.of("WAREHOUSE_MANAGER", "WAREHOUSE_WORKER")) {
            assertProblem(retry(token(UUID.randomUUID(), null, role), order.id(), 1), 403, "ACCESS_DENIED");
        }
        assertProblem(retry(token(UUID.randomUUID(), UUID.randomUUID(), "SELLER"), order.id(), 1), 404,
                "RESOURCE_NOT_FOUND");
        assertProblem(retry(seller, UUID.randomUUID(), 1), 404, "RESOURCE_NOT_FOUND");
        assertUnchanged(order.id());

        InventoryStub.reset();
        assertThat(retry(token(admin, null, "ADMIN"), order.id(), 1).status()).isEqualTo(200);
        assertThat(json.readTree(InventoryStub.calls().getFirst().body()).get("sellerId").asString())
                .isEqualTo(sellerId.toString());
        assertThat(published(order.id(), RETRIED).getFirst().get("data").get("retriedByUserId").asString())
                .isEqualTo(admin.toString());
        assertThat(audited(order.id(), "RESERVATION_RETRIED").getFirst().get("actorId").asString())
                .isEqualTo(admin.toString());
    }

    private static void assertProblem(Result result, int status, String code) {
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.body().get("code").asString()).isEqualTo(code);
    }

    private void assertUnchanged(UUID orderId) {
        assertThat(row(orderId)).containsEntry("status", "ON_HOLD").containsEntry("version", 1L)
                .containsEntry("reservation_attempts", 1)
                .containsEntry("hold_reason", "INSUFFICIENT_STOCK");
        assertThat(row(orderId).get("hold_shortages")).isNotNull();
        assertThat(published(orderId, RETRIED)).isEmpty();
        assertThat(audited(orderId, "RESERVATION_RETRIED")).isEmpty();
    }
}
