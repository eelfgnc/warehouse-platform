package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** UC-FULFILLMENT-010. */
class PickOrderIntegrationTest extends PickTestBase {

    @Autowired TaskListener tasks;

    /** Criteria 1, 4 (blanks) and 5: the task has not been started (A1). */
    @Test
    void aMatchingPickOfAReadyOrderStoresEventAndAudit() throws Exception {
        Ready order = readyToPick();
        Map<String, Object> body = confirmation(order, 1);
        entries(body).get(2).put("barcodes", List.of("  " + secondBarcode + " ", firstBarcode + "\n"));
        entries(body).get(0).remove("barcodes");

        Result result = pick(order.id(), body);

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.body().get("status").asString()).isEqualTo("PICKED");
        assertThat(result.body().get("version").asLong()).isEqualTo(2);
        assertThat(result.body().get("pickedBy").asString()).isEqualTo(workerId.toString());
        assertThat(result.body().get("pickList")).hasSize(3);
        assertThat(result.body().has("pickingStartedAt")).isFalse();
        assertThat(row(order.id())).containsEntry("status", "PICKED").containsEntry("picked_by", workerId)
                .containsEntry("updated_by", workerId).containsEntry("version", 2L);
        assertThat(row(order.id()).get("picked_at")).isNotNull();

        assertThat(published(order.id(), PICKED)).hasSize(1);
        JsonNode event = published(order.id(), PICKED).getFirst();
        assertThat(event.get("subject").asString()).isEqualTo(order.id().toString());
        assertThat(event.get("sellerid").asString()).isEqualTo(sellerId.toString());
        JsonNode data = event.get("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("orderId", "orderNumber", "sellerId", "orderType",
                "warehouseId", "picked", "pickedByUserId", "pickedAt");
        assertThat(data.get("orderType").asString()).isEqualTo("STANDARD");
        assertThat(data.get("warehouseId").asString()).isEqualTo(warehouseId.toString());
        assertThat(data.get("pickedByUserId").asString()).isEqualTo(workerId.toString());
        assertThat(data.get("pickedAt").asString()).isEqualTo(result.body().get("pickedAt").asString());
        assertThat(data.get("picked")).hasSize(3);
        for (JsonNode picked : data.get("picked")) {
            assertThat(picked.propertyNames()).containsExactlyInAnyOrder("productId", "locationId", "quantity",
                    "unitIds");
            JsonNode allocation = order.pickList().stream()
                    .filter(a -> a.get("locationId").equals(picked.get("locationId"))).findFirst().orElseThrow();
            assertThat(picked.get("productId")).isEqualTo(allocation.get("productId"));
            assertThat(picked.get("quantity").asInt()).isEqualTo(allocation.get("quantity").asInt());
            if (picked.get("productId").asString().equals(order.phone().toString())) {
                assertThat(picked.get("unitIds")).extracting(JsonNode::asString)
                        .containsExactlyInAnyOrder(firstUnit.toString(), secondUnit.toString());
            } else {
                assertThat(picked.get("unitIds")).isEmpty();
            }
        }

        assertThat(audited(order.id(), PICK_AUDIT)).hasSize(1);
        JsonNode audit = audited(order.id(), PICK_AUDIT).getFirst();
        assertThat(audit.get("actorId").asString()).isEqualTo(workerId.toString());
        assertThat(audit.get("actorRoles").get(0).asString()).isEqualTo("WAREHOUSE_WORKER");
        assertThat(audit.get("sellerId").asString()).isEqualTo(sellerId.toString());
        assertThat(audit.get("warehouseId").asString()).isEqualTo(warehouseId.toString());
        assertThat(audit.get("resourceType").asString()).isEqualTo("FULFILLMENT_ORDER");
        assertThat(audit.get("details").propertyNames()).containsExactlyInAnyOrder("orderNumber", "lineCount",
                "totalQuantity");
        assertThat(audit.get("details").get("lineCount").asInt()).isEqualTo(2);
        assertThat(audit.get("details").get("totalQuantity").asInt()).isEqualTo(5);
    }

    /** A2: any worker or manager of the warehouse, not only the one who started the task. */
    @Test
    void aManagerPicksAnOrderAnotherWorkerStarted() throws Exception {
        Ready order = readyToPick();
        tasks.onTaskEvent(taskEvent(UUID.randomUUID(), task(order.id())));
        assertThat(status(order.id())).isEqualTo("PICKING");
        UUID managerId = UUID.randomUUID();

        Result result = pick(staff(managerId, "WAREHOUSE_MANAGER", warehouseId), order.id(),
                UUID.randomUUID().toString(), confirmation(order, 2));

        assertThat(result.status()).isEqualTo(200);
        assertThat(row(order.id())).containsEntry("status", "PICKED").containsEntry("picked_by", managerId)
                .containsEntry("picking_started_by", workerId);
    }

    /** A1: the start of the task arrives after the pick. */
    @Test
    void aLateStartOfTheTaskLeavesTheOrderPicked() throws Exception {
        Ready order = readyToPick();
        assertThat(pick(order.id(), confirmation(order, 1)).status()).isEqualTo(200);
        UUID eventId = UUID.randomUUID();

        tasks.onTaskEvent(taskEvent(eventId, task(order.id())));

        assertThat(row(order.id())).containsEntry("status", "PICKED").containsEntry("version", 2L);
        assertThat(row(order.id()).get("picking_started_at")).isNull();
        assertThat(processed(eventId)).isEqualTo(1);
    }

    /** Criterion 2: another unit of the same product is no substitute. */
    @Test
    void anotherBarcodeIsAMismatch() throws Exception {
        Ready order = readyToPick();
        Map<String, Object> body = confirmation(order, 1);
        entries(body).get(2).put("barcodes", List.of(firstBarcode, "IU0000099999"));

        Result result = pick(order.id(), body);

        assertMismatch(result, tuple("allocations[2].barcodes[1]", "UNEXPECTED_BARCODE"),
                tuple("allocations[2].barcodes", "MISSING_BARCODE"));
        assertThat(result.body().get("errors").get(1).get("message").asString()).contains(secondBarcode);
        assertNotPicked(order.id(), "READY_FOR_PICKING", 1);
        assertThat(keysOf(workerId)).isZero();
    }

    /** Criterion 3, BR-1: no short picks. */
    @Test
    void aLowerQuantityIsAMismatch() throws Exception {
        Ready order = readyToPick();
        Map<String, Object> body = confirmation(order, 1);
        entries(body).get(1).put("quantity", 1);

        assertMismatch(pick(order.id(), body), tuple("allocations[1].quantity", "QUANTITY_MISMATCH"));

        assertNotPicked(order.id(), "READY_FOR_PICKING", 1);
    }

    /** Criterion 4. */
    @Test
    void aBarcodeInAnotherLetterCaseIsAMismatch() throws Exception {
        Ready order = readyToPick();
        Map<String, Object> body = confirmation(order, 1);
        entries(body).get(2).put("barcodes", List.of(firstBarcode.toLowerCase(), secondBarcode));

        assertMismatch(pick(order.id(), body), tuple("allocations[2].barcodes[0]", "UNEXPECTED_BARCODE"),
                tuple("allocations[2].barcodes", "MISSING_BARCODE"));
        assertNotPicked(order.id(), "READY_FOR_PICKING", 1);
    }

    /** E1: two entries for one allocation, one allocation left out. */
    @Test
    void duplicateAndMissingAllocationsAreAMismatch() throws Exception {
        Ready order = readyToPick();
        Map<String, Object> body = confirmation(order, 1);
        entries(body).set(0, entries(body).get(1));

        assertMismatch(pick(order.id(), body), tuple("allocations[1].allocationId", "DUPLICATE_ALLOCATION"),
                tuple("allocations", "MISSING_ALLOCATION"));
        assertNotPicked(order.id(), "READY_FOR_PICKING", 1);
    }

    /** Criterion 6, E2. */
    @Test
    void aCancelledOrderCannotBePicked() throws Exception {
        Ready order = readyToPick();
        jdbc.sql("""
                UPDATE fulfillment_order SET status = 'CANCELLED', cancelled_at = now(), cancelled_by = ?,
                       cancelled_by_role = 'SELLER', cancelled_from_status = 'READY_FOR_PICKING'
                WHERE id = ?
                """).params(userId, order.id()).update();

        assertProblem(pick(order.id(), confirmation(order, 1)), 409, "INVALID_STATE_TRANSITION");

        assertNotPicked(order.id(), "CANCELLED", 1);
    }

    /** E2: a second confirmation with another key, with the old or the new version. */
    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void aPickedOrderCannotBePickedAgain(long version) throws Exception {
        Ready order = readyToPick();
        assertThat(pick(order.id(), confirmation(order, 1)).status()).isEqualTo(200);

        assertProblem(pick(order.id(), confirmation(order, version)), 409, "INVALID_STATE_TRANSITION");

        assertThat(published(order.id(), PICKED)).hasSize(1);
        assertThat(audited(order.id(), PICK_AUDIT)).hasSize(1);
    }

    /** E3. */
    @Test
    void anOldVersionIsRejected() throws Exception {
        Ready order = readyToPick();

        assertProblem(pick(order.id(), confirmation(order, 0)), 409, "CONCURRENT_MODIFICATION");

        assertNotPicked(order.id(), "READY_FOR_PICKING", 1);
    }

    /** Criterion 7, A3: a retry after a lost answer. */
    @Test
    void theSameKeyAndBodyReturnTheFirstAnswer() throws Exception {
        Ready order = readyToPick();
        String key = UUID.randomUUID().toString();
        Map<String, Object> body = confirmation(order, 1);
        Result first = pick(worker, order.id(), key, body);

        Result second = pick(worker, order.id(), key, body);

        assertThat(first.status()).isEqualTo(200);
        assertThat(second.status()).isEqualTo(200);
        assertThat(second.body()).isEqualTo(first.body());
        assertThat(published(order.id(), PICKED)).hasSize(1);
        assertThat(audited(order.id(), PICK_AUDIT)).hasSize(1);
    }

    /** E4. */
    @Test
    void theSameKeyWithAnotherBodyOrOrderIsRejected() throws Exception {
        Ready order = readyToPick();
        String key = UUID.randomUUID().toString();
        assertThat(pick(worker, order.id(), key, confirmation(order, 1)).status()).isEqualTo(200);

        assertProblem(pick(worker, order.id(), key, confirmation(order, 2)), 422, "IDEMPOTENCY_KEY_REUSED");
        assertProblem(pick(worker, UUID.randomUUID(), key, confirmation(order, 1)), 422, "IDEMPOTENCY_KEY_REUSED");
        assertThat(published(order.id(), PICKED)).hasSize(1);
    }

    /** A rejected pick keeps no key, so the corrected confirmation can use it. */
    @Test
    void theKeyOfAMismatchCanBeUsedAgain() throws Exception {
        Ready order = readyToPick();
        String key = UUID.randomUUID().toString();
        Map<String, Object> wrong = confirmation(order, 1);
        entries(wrong).get(1).put("quantity", 3);
        assertProblem(pick(worker, order.id(), key, wrong), 422, "PICK_MISMATCH");

        assertThat(pick(worker, order.id(), key, confirmation(order, 1)).status()).isEqualTo(200);
    }

    /** E4, BR-6. */
    @Test
    void theIdempotencyKeyIsRequired() throws Exception {
        Ready order = readyToPick();

        for (String key : java.util.Arrays.asList(null, "", "not-a-uuid")) {
            Result result = pick(worker, order.id(), key, confirmation(order, 1));
            assertProblem(result, 400, "VALIDATION_FAILED");
            assertThat(result.body().get("errors").get(0).get("field").asString()).isEqualTo("Idempotency-Key");
        }

        assertNotPicked(order.id(), "READY_FOR_PICKING", 1);
    }

    /** E5, criterion 8, BR-4. */
    @Test
    void anOrderOutsideTheCallersWarehousesIsNotFound() throws Exception {
        Ready order = readyToPick();
        UUID other = UUID.randomUUID();
        for (String caller : List.of(staff(other, "WAREHOUSE_WORKER", UUID.randomUUID()),
                staff(other, "WAREHOUSE_MANAGER", UUID.randomUUID()), token(other, null, "WAREHOUSE_WORKER"),
                token(other, null, "ADMIN", "WAREHOUSE_WORKER"))) {
            assertProblem(pick(caller, order.id(), UUID.randomUUID().toString(), confirmation(order, 1)), 404,
                    "RESOURCE_NOT_FOUND");
        }
        assertProblem(pick(UUID.randomUUID(), confirmation(order, 1)), 404, "RESOURCE_NOT_FOUND");
        Placed withoutWarehouse = placed(1);
        assertProblem(pick(withoutWarehouse.id(), confirmation(order, 0)), 404, "RESOURCE_NOT_FOUND");

        assertNotPicked(order.id(), "READY_FOR_PICKING", 1);
    }

    /** E7, criteria 8 and 10. */
    @Test
    void onlyWorkersAndManagersPick() throws Exception {
        Ready order = readyToPick();
        String key = UUID.randomUUID().toString();

        for (String caller : List.of(staff(UUID.randomUUID(), "ADMIN", warehouseId), seller)) {
            assertProblem(pick(caller, order.id(), key, confirmation(order, 1)), 403, "ACCESS_DENIED");
        }
        assertProblem(pick(null, order.id(), key, confirmation(order, 1)), 401, "UNAUTHENTICATED");
        assertProblem(pick("Bearer nonsense", order.id(), key, confirmation(order, 1)), 401, "UNAUTHENTICATED");

        assertNotPicked(order.id(), "READY_FOR_PICKING", 1);
    }

    /** E6, TL-1. */
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"allocations\":[{\"allocationId\":\"00000000-0000-0000-0000-000000000001\",\"quantity\":1}]}",
            "{\"version\":1}",
            "{\"version\":1,\"allocations\":[]}",
            "{\"version\":1,\"allocations\":[null]}",
            "{\"version\":1,\"allocations\":[{\"quantity\":1}]}",
            "{\"version\":1,\"allocations\":[{\"allocationId\":\"00000000-0000-0000-0000-000000000001\"}]}",
            "{\"version\":1,\"allocations\":[{\"allocationId\":\"00000000-0000-0000-0000-000000000001\","
                    + "\"quantity\":1,\"barcodes\":[null]}]}"})
    void missingValuesAreInvalid(String body) throws Exception {
        Ready order = readyToPick();

        assertProblem(pick(order.id(), body), 422, "VALIDATION_FAILED");

        assertNotPicked(order.id(), "READY_FOR_PICKING", 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{",
            "{\"version\":\"1\",\"allocations\":[]}",
            "{\"version\":1,\"allocations\":[{\"allocationId\":\"00000000-0000-0000-0000-000000000001\","
                    + "\"quantity\":1.5}]}"})
    void aMalformedBodyIsRejected(String body) throws Exception {
        Ready order = readyToPick();

        assertProblem(pick(order.id(), body), 400, "MALFORMED_REQUEST");

        assertNotPicked(order.id(), "READY_FOR_PICKING", 1);
    }

    private static void assertMismatch(Result result, org.assertj.core.groups.Tuple... errors) {
        assertProblem(result, 422, "PICK_MISMATCH");
        assertThat(result.body().get("errors"))
                .extracting(e -> e.get("field").asString(), e -> e.get("code").asString())
                .containsExactly(errors);
    }
}
