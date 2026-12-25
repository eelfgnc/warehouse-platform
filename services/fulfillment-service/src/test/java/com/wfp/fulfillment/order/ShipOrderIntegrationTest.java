package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** UC-FULFILLMENT-012: shipping an order with carrier and tracking number. */
class ShipOrderIntegrationTest extends ShipTestBase {

    /** UC-FULFILLMENT-012 AC 1: 200, SHIPPED, event with units and lines, audit entry. */
    @Test
    void aPackedOrderIsShipped() throws Exception {
        Ready order = packed();

        Result result = ship(order.id(), shipment());

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.body().get("status").asString()).isEqualTo("SHIPPED");
        assertThat(result.body().get("version").asLong()).isEqualTo(4);
        assertThat(result.body().get("carrier").asString()).isEqualTo("DHL");
        assertThat(result.body().get("trackingNumber").asString()).isEqualTo("TRK-123");
        assertThat(result.body().get("shippedBy").asString()).isEqualTo(workerId.toString());
        assertThat(result.body().get("parcel").get("weightGrams").asInt()).isEqualTo(1250);
        assertThat(row(order.id())).containsEntry("status", "SHIPPED").containsEntry("version", 4L)
                .containsEntry("carrier", "DHL").containsEntry("tracking_number", "TRK-123")
                .containsEntry("shipped_by", workerId).containsEntry("updated_by", workerId);
        assertThat(row(order.id()).get("shipped_at")).isNotNull();

        assertThat(published(order.id(), SHIPPED)).singleElement().satisfies(event -> {
            assertThat(event.get("subject").asString()).isEqualTo(order.id().toString());
            assertThat(event.get("sellerid").asString()).isEqualTo(sellerId.toString());
            JsonNode data = event.get("data");
            assertThat(data.propertyNames()).containsExactlyInAnyOrder("orderId", "orderNumber", "sellerId",
                    "orderType", "warehouseId", "carrier", "trackingNumber", "unitIds", "lines", "shippedByUserId",
                    "shippedAt");
            assertThat(data.get("orderType").asString()).isEqualTo("STANDARD");
            assertThat(data.get("carrier").asString()).isEqualTo("DHL");
            assertThat(data.get("trackingNumber").asString()).isEqualTo("TRK-123");
            assertThat(uuids(data.get("unitIds"))).containsExactlyInAnyOrder(firstUnit, secondUnit);
            assertThat(data.get("lines")).isEqualTo(json.readTree(("[{\"productId\":\"%s\",\"quantity\":3},"
                    + "{\"productId\":\"%s\",\"quantity\":2}]").formatted(order.mug(), order.phone())));
            assertThat(data.get("shippedByUserId").asString()).isEqualTo(workerId.toString());
            assertThat(data.get("shippedAt").asString()).isEqualTo(result.body().get("shippedAt").asString());
        });
        assertThat(audited(order.id(), SHIP_AUDIT)).singleElement().satisfies(entry -> {
            assertThat(entry.get("actorId").asString()).isEqualTo(workerId.toString());
            assertThat(entry.get("sellerId").asString()).isEqualTo(sellerId.toString());
            assertThat(entry.get("warehouseId").asString()).isEqualTo(warehouseId.toString());
            assertThat(entry.get("resourceType").asString()).isEqualTo("FULFILLMENT_ORDER");
            assertThat(entry.get("details")).isEqualTo(json.readTree(("{\"orderNumber\":\"%s\","
                    + "\"carrier\":\"DHL\",\"trackingNumber\":\"TRK-123\"}")
                    .formatted(result.body().get("orderNumber").asString())));
        });
    }

    /** UC-FULFILLMENT-012 AC 2: the seller sees carrier and tracking number, but no staff or warehouse data. */
    @Test
    void theSellerSeesCarrierAndTrackingNumberOnlyAfterShipping() throws Exception {
        Ready order = packed();
        assertThat(read(seller, "/" + order.id()).body().propertyNames())
                .doesNotContain("carrier", "trackingNumber", "shippedAt");

        assertThat(ship(order.id(), shipment()).status()).isEqualTo(200);
        JsonNode view = read(seller, "/" + order.id()).body();

        assertThat(view.get("status").asString()).isEqualTo("SHIPPED");
        assertThat(view.get("carrier").asString()).isEqualTo("DHL");
        assertThat(view.get("trackingNumber").asString()).isEqualTo("TRK-123");
        assertThat(view.get("shippedAt")).isNotNull();
        assertThat(view.propertyNames()).doesNotContain("shippedBy", "warehouseId", "pickList", "parcel");
        assertThat(view.toString()).doesNotContain(workerId.toString(), warehouseId.toString());
    }

    /** BR-3 of UC-FULFILLMENT-014 (trimmed); the length limit counts what is stored. A manager may ship. */
    @Test
    void surroundingBlanksAreRemovedBeforeTheLengthIsChecked() throws Exception {
        Ready order = packed();
        String carrier = "c".repeat(100);
        String tracking = "t".repeat(100);
        Map<String, Object> body = shipment();
        body.put("carrier", "  " + carrier + "\n");
        body.put("trackingNumber", "\t" + tracking + " ");
        String manager = staff(UUID.randomUUID(), "WAREHOUSE_MANAGER", warehouseId);

        Result result = ship(manager, order.id(), UUID.randomUUID().toString(), body);

        assertThat(result.status()).isEqualTo(200);
        assertThat(row(order.id())).containsEntry("carrier", carrier).containsEntry("tracking_number", tracking);
    }

    /** UC-FULFILLMENT-012 AC 3 and E1. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\t\n"})
    void aMissingTrackingNumberIsRefused(String tracking) throws Exception {
        Ready order = packed();
        Map<String, Object> body = shipment();
        body.put("trackingNumber", tracking);

        Result result = ship(order.id(), body);

        assertProblem(result, 422, "TRACKING_NUMBER_REQUIRED");
        assertThat(result.body().get("errors").get(0).get("field").asString()).isEqualTo("trackingNumber");
        assertNotShipped(order.id(), "PACKED", 3);
    }

    /** UC-FULFILLMENT-012 AC 3, E2 and the version of the validation table. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "carrier|", "carrier|'   '", "carrier|long", "trackingNumber|long", "carrier|nul", "trackingNumber|nul",
            "version|"})
    void brokenFieldRulesAreRefused(String field, String value) throws Exception {
        Ready order = packed();
        Map<String, Object> body = shipment();
        body.put(field, "long".equals(value) ? "x".repeat(101) : "nul".equals(value) ? "a\u0000b" : value);

        Result result = ship(order.id(), body);

        assertProblem(result, 422, "VALIDATION_FAILED");
        assertThat(result.body().get("errors").get(0).get("field").asString()).isEqualTo(field);
        assertNotShipped(order.id(), "PACKED", 3);
    }

    /** UC-FULFILLMENT-012 AC 4 and E3: a picked order is not packed yet. */
    @Test
    void anOrderThatIsNotPackedCannotBeShipped() throws Exception {
        Ready order = picked();
        Map<String, Object> body = shipment();
        body.put("version", 2);

        assertProblem(ship(order.id(), body), 409, "INVALID_STATE_TRANSITION");
        assertNotShipped(order.id(), "PICKED", 2);
    }

    /** E3 and BR-4: SHIPPED is final; it is neither shipped again nor cancelled. */
    @Test
    void aShippedOrderIsNeitherShippedAgainNorCancelled() throws Exception {
        Ready order = packed();
        assertThat(ship(order.id(), shipment()).status()).isEqualTo(200);
        Map<String, Object> again = shipment();
        again.put("version", 4);
        again.put("trackingNumber", "OTHER");

        assertProblem(ship(order.id(), again), 409, "INVALID_STATE_TRANSITION");

        String manager = staff(UUID.randomUUID(), "WAREHOUSE_MANAGER", warehouseId);
        assertThat(cancel(OPS, manager, order.id(), "{\"version\":4,\"reasonCode\":\"OTHER\"}"))
                .isEqualTo(409);
        assertThat(cancel(ORDERS, seller, order.id(), "{\"version\":4}")).isEqualTo(409);
        assertThat(row(order.id())).containsEntry("status", "SHIPPED").containsEntry("version", 4L)
                .containsEntry("tracking_number", "TRK-123");
        assertThat(published(order.id(), SHIPPED)).hasSize(1);
    }

    /** E4. */
    @Test
    void anOldVersionIsRefused() throws Exception {
        Ready order = packed();
        Map<String, Object> body = shipment();
        body.put("version", 2);

        assertProblem(ship(order.id(), body), 409, "CONCURRENT_MODIFICATION");
        assertNotShipped(order.id(), "PACKED", 3);
    }

    /** UC-FULFILLMENT-012 AC 5, A1 and E5: a lost answer is repeated with the same key. */
    @Test
    void aRepeatWithTheSameKeyReturnsTheFirstAnswer() throws Exception {
        Ready order = packed();
        String key = UUID.randomUUID().toString();
        Result first = ship(worker, order.id(), key, shipment());
        Map<String, Object> other = shipment();
        other.put("trackingNumber", "OTHER");

        Result repeat = ship(worker, order.id(), key, shipment());

        assertThat(repeat.status()).isEqualTo(200);
        assertThat(repeat.body()).isEqualTo(first.body());
        assertProblem(ship(worker, order.id(), key, other), 422, "IDEMPOTENCY_KEY_REUSED");
        assertThat(published(order.id(), SHIPPED)).hasSize(1);
        assertThat(audited(order.id(), SHIP_AUDIT)).hasSize(1);
    }

    /** E5: a refused request releases its key. */
    @Test
    void theKeyOfARefusedRequestCanBeUsedAgain() throws Exception {
        Ready order = packed();
        String key = UUID.randomUUID().toString();
        Map<String, Object> body = shipment();
        body.put("trackingNumber", " ");
        assertProblem(ship(worker, order.id(), key, body), 422, "TRACKING_NUMBER_REQUIRED");

        assertThat(ship(worker, order.id(), key, shipment()).status()).isEqualTo(200);
    }

    /** E5 and BR-5: the key is required and is a UUID. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "not-a-uuid"})
    void theIdempotencyKeyIsRequired(String key) throws Exception {
        Ready order = packed();

        assertProblem(ship(worker, order.id(), key, shipment()), 400, "VALIDATION_FAILED");
        assertNotShipped(order.id(), "PACKED", 3);
    }

    /** UC-FULFILLMENT-012 AC 7, E6 and E7: 401, 403 and, out of scope, 404. */
    @Test
    void onlyStaffOfTheWarehouseShip() throws Exception {
        Ready order = packed();
        String key = UUID.randomUUID().toString();
        String elsewhere = staff(UUID.randomUUID(), "WAREHOUSE_WORKER", UUID.randomUUID());
        String admin = staff(UUID.randomUUID(), "ADMIN", warehouseId);

        assertThat(ship(null, order.id(), key, shipment()).status()).isEqualTo(401);
        assertThat(ship("Bearer nonsense", order.id(), key, shipment()).status()).isEqualTo(401);
        assertProblem(ship(seller, order.id(), key, shipment()), 403, "ACCESS_DENIED");
        assertProblem(ship(admin, order.id(), key, shipment()), 403, "ACCESS_DENIED");
        assertProblem(ship(elsewhere, order.id(), key, shipment()), 404, "RESOURCE_NOT_FOUND");
        assertProblem(ship(UUID.randomUUID(), shipment()), 404, "RESOURCE_NOT_FOUND");
        assertNotShipped(order.id(), "PACKED", 3);
    }

    /** A2: the same flow for a return-to-seller order. Nothing creates one yet, so a packed order is turned into one. */
    @Test
    void aReturnToSellerOrderIsShippedTheSameWay() throws Exception {
        Ready order = packed();
        UUID lot = UUID.randomUUID();
        jdbc.sql("""
                UPDATE fulfillment_order SET order_type = 'RETURN_TO_SELLER', quarantine_lot_id = ?,
                    order_number = replace(order_number, 'FO-', 'RS-'), reservation_id = NULL,
                    external_order_reference = NULL, sales_channel = NULL
                WHERE id = ?
                """).params(lot, order.id()).update();

        assertThat(ship(order.id(), shipment()).status()).isEqualTo(200);

        assertThat(published(order.id(), SHIPPED)).singleElement().satisfies(event -> {
            assertThat(event.get("data").get("orderType").asString()).isEqualTo("RETURN_TO_SELLER");
            assertThat(event.get("data").get("quarantineLotId").asString()).isEqualTo(lot.toString());
            assertThat(uuids(event.get("data").get("unitIds"))).containsExactlyInAnyOrderElementsOf(
                    List.of(firstUnit, secondUnit));
        });
    }

    private static List<UUID> uuids(JsonNode array) {
        return array.valueStream().map(id -> UUID.fromString(id.asString())).toList();
    }

    private int cancel(String base, String authorization, UUID orderId, String body) throws Exception {
        return mvc.perform(post(base + "/" + orderId + "/cancel").header("Authorization", authorization)
                .contentType("application/json").content(body)).andReturn().getResponse().getStatus();
    }
}
