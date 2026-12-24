package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.wfp.fulfillment.support.InventoryStub;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;

/** UC-FULFILLMENT-001 against the stubbed pre-check of UC-INVENTORY-011. */
@ExtendWith(OutputCaptureExtension.class)
class CreateOrderIntegrationTest extends OrderTestBase {

    @Autowired KafkaTemplate<Object, Object> kafka;

    /** UC-FULFILLMENT-001 criterion 1; BR-2, BR-10, BR-11; the forwarded token of main flow step 5. */
    @Test
    void createsAnOrderAwaitingReservation() throws Exception {
        UUID first = product(sellerId, "SKU-A", true);
        UUID second = product(sellerId, "SKU-B", true);
        Map<String, Object> body = order(List.of(line(second, 2), line(first, 100_000)));
        body.put("sellerId", sellerId);

        Result created = create(body);

        assertThat(created.status()).isEqualTo(201);
        String id = created.body().get("id").asString();
        assertThat(created.location()).isEqualTo(ORDERS + "/" + id);
        assertThat(created.body().get("orderNumber").asString()).matches("^FO-[0-9]{8}$");
        assertThat(created.body().get("status").asString()).isEqualTo("AWAITING_RESERVATION");
        assertThat(created.body().get("type").asString()).isEqualTo("STANDARD");
        assertThat(created.body().get("version").asLong()).isZero();
        assertThat(created.body().get("packingAttachmentIds").size()).isZero();
        assertThat(created.body().toString()).doesNotContainIgnoringCase("warehouse")
                .doesNotContain("holdReason", "carrier", "trackingNumber", "reservationAttempts");
        assertThat(created.body().get("lines").valueStream().map(l -> l.get("sku").asString()))
                .containsExactly("SKU-B", "SKU-A");
        assertThat(created.body().at("/recipient/address/line2").asString()).isEqualTo(LINE2);

        assertThat(jdbc.sql("""
                SELECT status, reservation_attempts, created_by, warehouse_id FROM fulfillment_order WHERE id = ?::uuid
                """).param(id).query().singleRow())
                .containsEntry("status", "AWAITING_RESERVATION").containsEntry("reservation_attempts", 1)
                .containsEntry("created_by", userId).containsEntry("warehouse_id", null);
        assertThat(jdbc.sql("""
                SELECT line_no || ':' || sku || ':' || product_name || ':' || tracking_mode || ':' || quantity
                       || ':' || seller_id
                FROM fulfillment_order_line WHERE order_id = ?::uuid ORDER BY line_no
                """).param(id).query(String.class).list())
                .containsExactly("1:SKU-B:Mug:QUANTITY:2:" + sellerId, "2:SKU-A:Mug:QUANTITY:100000:" + sellerId);

        assertThat(InventoryStub.calls()).singleElement().satisfies(call -> {
            assertThat(call.path()).isEqualTo("/internal/v1/availability-checks");
            assertThat(call.authorization()).isEqualTo(seller);
            JsonNode sent = json.readTree(call.body());
            assertThat(sent.get("sellerId").asString()).isEqualTo(sellerId.toString());
            assertThat(sent.get("recipientCountry").asString()).isEqualTo("US");
            assertThat(sent.get("lines").get(0).get("productId").asString()).isEqualTo(second.toString());
            assertThat(sent.get("lines").get(0).get("quantity").asInt()).isEqualTo(2);
            assertThat(call.body()).doesNotContain(PERSONAL);
        });
    }

    /** UC-FULFILLMENT-001 criterion 2 and BR-12; event and audit contract of events.md. */
    @Test
    void writesEventAndAuditEntryWithoutBuyerData() throws Exception {
        UUID product = product(sellerId, "SKU-A", true);

        JsonNode order = create(order(List.of(line(product, 3)))).body();
        String id = order.get("id").asString();

        List<String> events = jdbc.sql("SELECT payload::text FROM outbox_event WHERE message_key = ? ORDER BY seq")
                .param(id).query(String.class).list();
        assertThat(events).hasSize(2).allSatisfy(e -> assertThat(e).doesNotContain(PERSONAL));

        JsonNode created = json.readTree(events.get(0));
        assertThat(created.get("type").asString()).isEqualTo("fulfillment.FulfillmentOrderCreated.v1");
        assertThat(created.get("subject").asString()).isEqualTo(id);
        assertThat(created.get("sellerid").asString()).isEqualTo(sellerId.toString());
        JsonNode data = created.get("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("orderId", "orderNumber", "sellerId", "orderType",
                "externalOrderReference", "salesChannel", "lines", "recipientCountry", "createdAt");
        assertThat(data.get("orderType").asString()).isEqualTo("STANDARD");
        assertThat(data.get("recipientCountry").asString()).isEqualTo("US");
        assertThat(data.get("createdAt").asString()).isEqualTo(order.get("createdAt").asString());
        assertThat(data.get("lines").get(0).propertyNames())
                .containsExactlyInAnyOrder("lineId", "productId", "sku", "trackingMode", "quantity");

        JsonNode audit = json.readTree(events.get(1)).get("data");
        assertThat(audit.get("action").asString()).isEqualTo("FULFILLMENT_ORDER_CREATED");
        assertThat(audit.get("actorId").asString()).isEqualTo(userId.toString());
        assertThat(audit.get("resourceType").asString()).isEqualTo("FULFILLMENT_ORDER");
        assertThat(audit.get("resourceId").asString()).isEqualTo(id);
        assertThat(audit.get("sellerId").asString()).isEqualTo(sellerId.toString());
        assertThat(audit.has("warehouseId")).isFalse();
        assertThat(audit.get("details").propertyNames())
                .containsExactlyInAnyOrder("orderNumber", "lineCount", "recipientCountry");
    }

    /** UC-FULFILLMENT-001 criterion 2: order, events and the stored answer are one transaction. */
    @Test
    void nothingIsStoredWhenTheOutboxFails(CapturedOutput output) throws Exception {
        UUID product = product();
        executeAsOwner("""
                CREATE FUNCTION fail_audit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'unavailable'; END $$""");
        executeAsOwner("CREATE TRIGGER fail_audit BEFORE INSERT ON outbox_event FOR EACH ROW "
                + "WHEN (NEW.payload->>'sellerid' = '" + sellerId + "' AND NEW.topic = 'audit.events') "
                + "EXECUTE FUNCTION fail_audit()");
        try {
            assertThat(create(order(List.of(line(product, 1)))).status()).isEqualTo(500);
        } finally {
            executeAsOwner("DROP FUNCTION fail_audit() CASCADE");
        }
        assertThat(ordersOf(sellerId)).isZero();
        assertThat(eventsOf(sellerId)).isZero();
        assertThat(keysOf(userId)).isZero();
        assertThat(output.getAll()).doesNotContain(PERSONAL);
    }

    /** UC-FULFILLMENT-001 criteria 3 and 4 (A1, E2). */
    @Test
    void theSameKeyReplaysTheFirstAnswer() throws Exception {
        UUID product = product();
        String key = UUID.randomUUID().toString();
        Map<String, Object> body = order(List.of(line(product, 1)));

        Result first = create(seller, key, body);
        // a later change of the product does not change the stored answer
        jdbc.sql("UPDATE product_summary SET active = false WHERE product_id = ?").param(product).update();
        Result second = create(seller, key, body);

        assertThat(second.status()).isEqualTo(201);
        assertThat(second.body()).isEqualTo(first.body());
        assertThat(second.location()).isEqualTo(first.location());
        assertThat(ordersOf(sellerId)).isEqualTo(1);
        assertThat(eventsOf(sellerId)).isEqualTo(2);
        assertThat(InventoryStub.calls()).hasSize(1);

        body.put("salesChannel", "Shopify");
        Result reused = create(seller, key, body);
        assertThat(reused.status()).isEqualTo(422);
        assertThat(reused.body().get("code").asString()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    /** UC-FULFILLMENT-001 criterion 10 (E3); no transaction is open while inventory is asked. */
    @Test
    void theSameKeyWhileRunningIsAConflict() throws Exception {
        UUID product = product();
        String key = UUID.randomUUID().toString();
        Map<String, Object> body = order(List.of(line(product, 1)));
        var release = new CountDownLatch(1);
        InventoryStub.answer(call -> {
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return InventoryStub.FULFILLABLE;
        });
        CompletableFuture<Result> first = CompletableFuture.supplyAsync(() -> {
            try {
                return create(seller, key, body);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        try {
            await().atMost(Duration.ofSeconds(10)).until(() -> InventoryStub.calls().size() == 1);
            // committed before the call, so visible to everybody
            assertThat(jdbc.sql("SELECT status FROM idempotency_record WHERE caller_id = ?").param(userId)
                    .query(String.class).single()).isEqualTo("IN_PROGRESS");

            Result second = create(seller, key, body);

            assertThat(second.status()).isEqualTo(409);
            assertThat(second.body().get("code").asString()).isEqualTo("IDEMPOTENCY_KEY_IN_PROGRESS");
        } finally {
            release.countDown();
        }
        assertThat(first.get(10, TimeUnit.SECONDS).status()).isEqualTo(201);
    }

    /** UC-FULFILLMENT-001 criterion 10 (E1). */
    @ParameterizedTest
    @CsvSource(value = {"NONE", "not-a-uuid", "0198c3a0-0000-7000-8000-000000000001-and-much-too-long-to-be-a-key"},
            nullValues = "NONE")
    void theKeyIsRequiredAndAUuid(String key) throws Exception {
        Result result = create(seller, key, order(List.of(line(product(), 1))));

        assertThat(result.status()).isEqualTo(400);
        assertThat(result.body().get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(result.body().at("/errors/0/field").asString()).isEqualTo("Idempotency-Key");
        assertThat(ordersOf(sellerId)).isZero();
    }

    /** UC-FULFILLMENT-001 criterion 5 (E10, A3, BR-6); TL-32. */
    @Test
    void refusesAnOrderThatCannotBeFulfilled(CapturedOutput output) throws Exception {
        UUID enough = product();
        UUID scarce = product();
        String key = UUID.randomUUID().toString();
        Map<String, Object> body = order(List.of(line(enough, 1), line(scarce, 6)));
        InventoryStub.answer(200, """
                {"fulfillable":false,"shortages":[{"productId":"%s","requested":6,"availableTotal":5,
                 "reason":"INSUFFICIENT_STOCK"}]}""".formatted(scarce));

        Result result = create(seller, key, body);

        assertThat(result.status()).isEqualTo(422);
        assertThat(result.body().get("code").asString()).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(result.body().get("errors").size()).isEqualTo(1);
        assertThat(result.body().at("/errors/0/field").asString()).isEqualTo("lines[1].quantity");
        assertThat(result.body().at("/errors/0/code").asString()).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(result.body().at("/errors/0/message").asString()).contains("6", "5");
        assertThat(result.body().toString()).doesNotContainIgnoringCase("warehouse").doesNotContain(PERSONAL);
        assertThat(ordersOf(sellerId)).isZero();
        assertThat(eventsOf(sellerId)).isZero();
        assertThat(keysOf(userId)).isZero();

        InventoryStub.reset();
        assertThat(create(seller, key, body).status()).isEqualTo(201);
        assertThat(InventoryStub.calls()).hasSize(1);
        assertThat(output.getAll()).doesNotContain(PERSONAL);
    }

    /** UC-FULFILLMENT-001 criterion 6 (E10). */
    @Test
    void saysWhenTheItemsCannotBeShippedTogether() throws Exception {
        UUID product = product();
        InventoryStub.answer(200, """
                {"fulfillable":false,"shortages":[{"productId":"%s","requested":5,"availableTotal":6,
                 "reason":"NOT_IN_SINGLE_WAREHOUSE"}]}""".formatted(product));

        Result result = create(order(List.of(line(product, 5))));

        assertThat(result.status()).isEqualTo(422);
        assertThat(result.body().get("code").asString()).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(result.body().get("detail").asString()).contains("cannot be shipped together");
        assertThat(result.body().at("/errors/0/field").asString()).isEqualTo("lines[0].quantity");
        assertThat(result.body().at("/errors/0/code").asString()).isEqualTo("NOT_IN_SINGLE_WAREHOUSE");
    }

    /** UC-FULFILLMENT-001 criterion 7 (E11): no order on an error, a timeout or an answer that says nothing. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "500 | {}",
            "403 | {}",
            "422 | {\"code\":\"VALIDATION_FAILED\"}",
            "200 | {}",
            "200 | not json",
            "200 | {\"fulfillable\":false,\"shortages\":[]}",
            "200 | {\"fulfillable\":false,\"shortages\":[{\"productId\":\"0198c3a0-0000-7000-8000-000000000009\","
                    + "\"requested\":1,\"availableTotal\":0,\"reason\":\"INSUFFICIENT_STOCK\"}]}"})
    void answers503WhenStockCannotBeChecked(int status, String answer) throws Exception {
        InventoryStub.answer(status, answer);

        assertUnavailable(create(order(List.of(line(product(), 1)))));
    }

    /** UC-FULFILLMENT-001 criterion 7 (E11). */
    @Test
    void answers503WhenInventoryIsTooSlow() throws Exception {
        InventoryStub.answer(call -> {
            try {
                Thread.sleep(2_500);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return InventoryStub.FULFILLABLE;
        });

        assertUnavailable(create(order(List.of(line(product(), 1)))));
    }

    private void assertUnavailable(Result result) {
        assertThat(result.status()).isEqualTo(503);
        assertThat(result.body().get("code").asString()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(ordersOf(sellerId)).isZero();
        assertThat(eventsOf(sellerId)).isZero();
        assertThat(keysOf(userId)).isZero();
    }

    /** UC-FULFILLMENT-001 criterion 8 (E6, E7, E8): inventory is not asked about a wrong line. */
    @Test
    void refusesWrongProductLines() throws Exception {
        UUID own = product();
        UUID foreign = product(UUID.randomUUID(), "SKU-F", true);
        UUID inactive = product(sellerId, "SKU-I", false);

        assertRefused(List.of(line(own, 1), line(foreign, 1)), "PRODUCT_NOT_FOUND", "lines[1].productId");
        assertRefused(List.of(line(UUID.randomUUID(), 1)), "PRODUCT_NOT_FOUND", "lines[0].productId");
        assertRefused(List.of(line(inactive, 1)), "PRODUCT_INACTIVE", "lines[0].productId");
        assertRefused(List.of(line(own, 1), line(own, 2)), "DUPLICATE_PRODUCT_LINE", "lines[1].productId");
        assertThat(InventoryStub.calls()).isEmpty();
        assertThat(ordersOf(sellerId)).isZero();
        assertThat(keysOf(userId)).isZero();
    }

    private void assertRefused(List<Map<String, Object>> lines, String code, String field) throws Exception {
        Result result = create(order(lines));
        assertThat(result.status()).isEqualTo(422);
        assertThat(result.body().get("code").asString()).isEqualTo(code);
        assertThat(result.body().at("/errors/0/field").asString()).isEqualTo(field);
    }

    /** UC-FULFILLMENT-001 criterion 9 (E5, E9, BR-3, TL-12): every field rule of the Validations table. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "NULL", value = {
            "recipient.name | NULL", "recipient.name | '   '", "recipient.name | LONG:201",
            "recipient.phone | NULL", "recipient.phone | 0555 0100", "recipient.phone | +0123",
            "recipient.email | NULL", "recipient.email | not-an-address", "recipient.email | LONGMAIL",
            "recipient.address.line1 | NULL", "recipient.address.line1 | LONG:201",
            "recipient.address.line2 | LONG:201", "recipient.address.city | NULL",
            "recipient.address.city | LONG:101", "recipient.address.postalCode | LONG:21",
            "recipient.address.region | LONG:101", "recipient.address.country | NULL",
            "recipient.address.country | us", "externalOrderReference | LONG:101", "salesChannel | LONG:101",
            "recipient.name | NUL"})
    @SuppressWarnings("unchecked")
    void validatesEveryField(String path, String value, CapturedOutput output) throws Exception {
        Map<String, Object> body = order(List.of(line(product(), 1)));
        Map<String, Object> target = body;
        String[] parts = path.split("\\.");
        for (int i = 0; i < parts.length - 1; i++) {
            target = (Map<String, Object>) target.get(parts[i]);
        }
        String given = value;
        if (value != null && value.startsWith("LONG:")) {
            given = "x".repeat(Integer.parseInt(value.substring(5)));
        } else if ("LONGMAIL".equals(value)) {
            given = "a".repeat(60) + "@" + ("b".repeat(60) + ".").repeat(4) + "test";
        } else if ("NUL".equals(value)) {
            given = "a\u0000b";
        }
        target.put(parts[parts.length - 1], given);

        Result result = create(body);

        assertThat(result.status()).isEqualTo(422);
        assertThat(result.body().get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(result.body().get("errors").valueStream().map(e -> e.get("field").asString())).contains(path);
        assertThat(ordersOf(sellerId)).isZero();
        assertThat(InventoryStub.calls()).isEmpty();
        assertThat(output.getAll()).doesNotContain(EMAIL, PHONE, LINE1);
    }

    /** UC-FULFILLMENT-001 criterion 9 (TL-12) and E5, E9. */
    @Test
    void validatesLinesAndSellerId() throws Exception {
        UUID product = product();
        var tooMany = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < 101; i++) {
            tooMany.add(line(UUID.randomUUID(), 1));
        }
        assertInvalid(order(tooMany), "lines");
        assertInvalid(order(List.of()), "lines");
        assertInvalid(order(List.of(line(product, 100_001))), "lines[0].quantity");
        assertInvalid(order(List.of(line(product, 0))), "lines[0].quantity");
        assertInvalid(order(List.of(line(product, null))), "lines[0].quantity");
        assertInvalid(order(List.of(line(null, 1))), "lines[0].productId");
        Map<String, Object> foreign = order(List.of(line(product, 1)));
        foreign.put("sellerId", UUID.randomUUID());
        assertInvalid(foreign, "sellerId");
        Map<String, Object> nobody = order(List.of(line(product, 1)));
        nobody.remove("recipient");
        assertInvalid(nobody, "recipient");
        assertThat(InventoryStub.calls()).isEmpty();
    }

    private void assertInvalid(Object body, String field) throws Exception {
        Result result = create(body);
        assertThat(result.status()).isEqualTo(422);
        assertThat(result.body().get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(result.body().at("/errors/0/field").asString()).isEqualTo(field);
    }

    /** UC-FULFILLMENT-001 E4. */
    @ParameterizedTest
    @ValueSource(strings = {"{", "{\"lines\":[{\"quantity\":\"5\"}]}", "{\"lines\":[{\"quantity\":1.5}]}"})
    void answers400ForMalformedBodies(String body) throws Exception {
        Result result = create(body);

        assertThat(result.status()).isEqualTo(400);
        assertThat(result.body().get("code").asString()).isEqualTo("MALFORMED_REQUEST");
    }

    /** UC-FULFILLMENT-001 E5: optional fields may be missing or blank. */
    @Test
    void acceptsAnOrderWithoutOptionalFields() throws Exception {
        Map<String, Object> body = order(List.of(line(product(), 1)));
        body.remove("externalOrderReference");
        body.put("salesChannel", "  ");

        Result result = create(body);

        assertThat(result.status()).isEqualTo(201);
        assertThat(result.body().has("externalOrderReference")).isFalse();
        assertThat(result.body().has("salesChannel")).isFalse();
    }

    /** UC-FULFILLMENT-001 criterion 11 (A2, BR-8, BR-10). */
    @Test
    void acceptsTheSameExternalReferenceTwice() throws Exception {
        UUID product = product();

        JsonNode first = create(order(List.of(line(product, 1)))).body();
        JsonNode second = create(order(List.of(line(product, 1)))).body();

        assertThat(ordersOf(sellerId)).isEqualTo(2);
        assertThat(second.get("orderNumber").asString()).isNotEqualTo(first.get("orderNumber").asString());
    }

    /** UC-FULFILLMENT-001 criterion 12 and BR-12. */
    @Test
    void logsNoBuyerData(CapturedOutput output) throws Exception {
        assertThat(create(order(List.of(line(product(), 1)))).status()).isEqualTo(201);
        InventoryStub.answer(503, "{}");
        assertThat(create(order(List.of(line(product(), 1)))).status()).isEqualTo(503);

        assertThat(output.getAll()).contains("Availability check failed").doesNotContain(PERSONAL);
    }

    /** UC-FULFILLMENT-001 criteria 13 and 14 (E12). */
    @Test
    void onlySellersCreateOrders() throws Exception {
        Object body = order(List.of(line(product(), 1)));
        String key = UUID.randomUUID().toString();

        assertThat(create(null, key, body).status()).isEqualTo(401);
        assertThat(create("Bearer nonsense", key, body).status()).isEqualTo(401);
        for (String role : List.of("ADMIN", "WAREHOUSE_WORKER", "WAREHOUSE_MANAGER")) {
            Result result = create(token(userId, null, role), key, body);
            assertThat(result.status()).as(role).isEqualTo(403);
            assertThat(result.body().get("code").asString()).isEqualTo("ACCESS_DENIED");
        }
        assertThat(create(token(userId, sellerId, "SELLER", "ADMIN"), key, body).status()).isEqualTo(403);
        assertThat(InventoryStub.calls()).isEmpty();
    }

    /**
     * UC-FULFILLMENT-013 criteria left to this issue: a newly created product can be ordered by its seller, and a
     * deactivated one is refused on new orders while existing orders stay as they are.
     */
    @Test
    void ordersFollowTheProductEvents() throws Exception {
        UUID product = UUID.randomUUID();
        sendProduct("catalog.ProductCreated.v1", product, 1, true);
        Object body = order(List.of(line(product, 1)));
        Result created = create(body);
        assertThat(created.status()).isEqualTo(201);

        sendProduct("catalog.ProductDeactivated.v1", product, 2, false);

        Result refused = create(body);
        assertThat(refused.status()).isEqualTo(422);
        assertThat(refused.body().get("code").asString()).isEqualTo("PRODUCT_INACTIVE");
        assertThat(read(seller, "/" + created.body().get("id").asString()).body()).isEqualTo(created.body());
    }

    private void sendProduct(String type, UUID product, int version, boolean active) {
        kafka.send("catalog.product.events", product.toString(), """
                {"specversion":"1.0","id":"%s","source":"/catalog-service","type":"%s","subject":"%s",
                 "time":"2026-10-07T14:03:22.123Z","datacontenttype":"application/json",
                 "data":{"productId":"%s","sellerId":"%s","sku":"SKU-E","name":"Mug","trackingMode":"SERIALIZED",
                         "active":%s,"trackingModeLocked":false,"version":%d,"occurredAt":"2026-10-07T14:03:22.123Z"}}
                """.formatted(UUID.randomUUID(), type, product, product, sellerId, active, version)).join();
        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.sql(
                        "SELECT count(*) FROM product_summary WHERE product_id = ? AND source_version = ?")
                .params(product, version).query(Integer.class).single() == 1);
    }
}
