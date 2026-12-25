package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.wfp.fulfillment.support.AttachmentStub;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** UC-FULFILLMENT-011: recording the packing of an order. */
class PackOrderIntegrationTest extends PackTestBase {

    /** UC-FULFILLMENT-011 AC 1: parcel and photos stored in order, event and audit entry written. */
    @Test
    void aPickedOrderIsPackedWithItsPhotos() throws Exception {
        Ready order = picked();
        List<UUID> photos = photos(2);

        Result result = pack(order.id(), parcel(photos));

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.body().get("status").asString()).isEqualTo("PACKED");
        assertThat(result.body().get("version").asLong()).isEqualTo(3);
        assertThat(result.body().get("packedBy").asString()).isEqualTo(workerId.toString());
        assertThat(uuids(result.body().get("packingAttachmentIds"))).containsExactlyElementsOf(photos);
        assertThat(result.body().get("parcel").get("weightGrams").asInt()).isEqualTo(1250);
        assertThat(uuids(result.body().get("parcel").get("attachmentIds"))).containsExactlyElementsOf(photos);
        assertThat(row(order.id())).containsEntry("status", "PACKED").containsEntry("version", 3L)
                .containsEntry("parcel_weight_grams", 1250).containsEntry("parcel_length_mm", 300)
                .containsEntry("parcel_width_mm", 200).containsEntry("parcel_height_mm", 100)
                .containsEntry("packed_by", workerId).containsEntry("updated_by", workerId);
        assertThat(storedPhotos(order.id())).containsExactlyElementsOf(photos);
        assertThat(jdbc.sql("SELECT DISTINCT seller_id FROM parcel_attachment WHERE order_id = ?").param(order.id())
                .query(UUID.class).list()).containsExactly(sellerId);

        // the contract of UC-ATTACHMENT-004, with the worker's own token
        assertThat(AttachmentStub.calls()).singleElement().satisfies(call -> {
            assertThat(call.path()).isEqualTo("/internal/v1/attachment-validations");
            assertThat(call.authorization()).isEqualTo(worker);
            assertThat(json.readTree(call.body()).get("sellerId").asString()).isEqualTo(sellerId.toString());
            assertThat(call.attachmentIds()).containsExactlyInAnyOrderElementsOf(photos);
        });

        assertThat(published(order.id(), PACKED)).singleElement().satisfies(event -> {
            assertThat(event.get("subject").asString()).isEqualTo(order.id().toString());
            assertThat(event.get("sellerid").asString()).isEqualTo(sellerId.toString());
            JsonNode data = event.get("data");
            assertThat(data.propertyNames()).containsExactlyInAnyOrder("orderId", "orderNumber", "sellerId",
                    "orderType", "warehouseId", "unitIds", "parcel", "attachmentIds", "packedByUserId", "packedAt");
            assertThat(data.get("orderType").asString()).isEqualTo("STANDARD");
            assertThat(data.get("warehouseId").asString()).isEqualTo(warehouseId.toString());
            assertThat(uuids(data.get("unitIds"))).containsExactlyInAnyOrder(firstUnit, secondUnit);
            assertThat(data.get("parcel")).isEqualTo(json.readTree(
                    "{\"weightGrams\":1250,\"lengthMm\":300,\"widthMm\":200,\"heightMm\":100}"));
            assertThat(uuids(data.get("attachmentIds"))).containsExactlyElementsOf(photos);
            assertThat(data.get("packedByUserId").asString()).isEqualTo(workerId.toString());
            assertThat(data.get("packedAt").asString()).isEqualTo(result.body().get("packedAt").asString());
        });
        assertThat(audited(order.id(), PACK_AUDIT)).singleElement().satisfies(entry -> {
            assertThat(entry.get("actorId").asString()).isEqualTo(workerId.toString());
            assertThat(entry.get("sellerId").asString()).isEqualTo(sellerId.toString());
            assertThat(entry.get("warehouseId").asString()).isEqualTo(warehouseId.toString());
            assertThat(entry.get("resourceType").asString()).isEqualTo("FULFILLMENT_ORDER");
            assertThat(entry.get("details").propertyNames()).containsExactlyInAnyOrder("orderNumber",
                    "weightGrams", "lengthMm", "widthMm", "heightMm", "photoCount");
            assertThat(entry.get("details").get("photoCount").asInt()).isEqualTo(2);
        });
    }

    /** UC-FULFILLMENT-011 AC 8 and BR-8: the seller sees the photos, not the parcel measures, staff or warehouse. */
    @Test
    void theSellerSeesThePhotosButNotTheParcel() throws Exception {
        Ready order = picked();
        List<UUID> photos = photos(2);
        assertThat(pack(order.id(), parcel(photos)).status()).isEqualTo(200);

        Result view = read(seller, "/" + order.id());

        assertThat(uuids(view.body().get("packingAttachmentIds"))).containsExactlyElementsOf(photos);
        assertThat(view.body().get("status").asString()).isEqualTo("PACKED");
        assertThat(view.body().propertyNames()).doesNotContain("parcel", "packedBy", "warehouseId", "pickList",
                "weightGrams", "lengthMm", "widthMm", "heightMm");
        assertThat(view.body().toString()).doesNotContain(workerId.toString(), warehouseId.toString(), "1250");
        var staffView = mvc.perform(get(OPS + "/" + order.id()).header("Authorization", worker)).andReturn()
                .getResponse();
        assertThat(json.readTree(staffView.getContentAsString()).get("parcel").get("heightMm").asInt())
                .isEqualTo(100);
    }

    /** UC-FULFILLMENT-011 AC 4 and A1: absent, null and empty lists call nothing. */
    @ParameterizedTest
    @ValueSource(strings = {"", ",\"attachmentIds\":null", ",\"attachmentIds\":[]"})
    void withoutPhotosAttachmentServiceIsNotCalled(String attachments) throws Exception {
        Ready order = picked();

        Result result = pack(order.id(),
                "{\"version\":2,\"weightGrams\":1,\"lengthMm\":1,\"widthMm\":1,\"heightMm\":1" + attachments + "}");

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.body().get("packingAttachmentIds")).isEmpty();
        assertThat(AttachmentStub.calls()).isEmpty();
        assertThat(published(order.id(), PACKED).getFirst().get("data").get("attachmentIds")).isEmpty();
    }

    /** BR-2 and BR-3: the limits themselves are allowed; a manager may pack (BR-7). */
    @Test
    void theLargestParcelWithTenPhotosIsAllowed() throws Exception {
        Ready order = picked();
        Map<String, Object> body = parcel(photos(10));
        body.put("weightGrams", 1_000_000);
        body.put("lengthMm", 3000);
        body.put("widthMm", 3000);
        body.put("heightMm", 3000);
        String manager = staff(UUID.randomUUID(), "WAREHOUSE_MANAGER", warehouseId);

        assertThat(pack(manager, order.id(), null, body).status()).isEqualTo(200);
        assertThat(storedPhotos(order.id())).hasSize(10);
    }

    /** UC-FULFILLMENT-011 AC 2 and E1. */
    @Test
    void elevenPhotosAreRefusedWithoutAsking() throws Exception {
        Ready order = picked();

        assertProblem(pack(order.id(), parcel(photos(11))), 422, "TOO_MANY_ATTACHMENTS");

        assertThat(AttachmentStub.calls()).isEmpty();
        assertNotPacked(order.id());
    }

    /** E6: a photo listed twice. */
    @Test
    void duplicatePhotosAreRefusedWithoutAsking() throws Exception {
        Ready order = picked();
        UUID photo = UUID.randomUUID();

        Result result = pack(order.id(), parcel(List.of(photo, UUID.randomUUID(), photo)));

        assertProblem(result, 422, "VALIDATION_FAILED");
        assertThat(result.body().get("errors").get(0).get("field").asString()).isEqualTo("attachmentIds[2]");
        assertThat(AttachmentStub.calls()).isEmpty();
        assertNotPacked(order.id());
    }

    /** UC-FULFILLMENT-011 AC 7 and E6 (TL-12). */
    @ParameterizedTest
    @CsvSource({"weightGrams,0", "weightGrams,1000001", "weightGrams,-5", "weightGrams,", "lengthMm,3001",
            "lengthMm,0", "widthMm,3001", "widthMm,", "heightMm,3001", "heightMm,0", "version,"})
    void aWrongOrMissingMeasureIsRefused(String field, Integer value) throws Exception {
        Ready order = picked();
        Map<String, Object> body = parcel(photos(1));
        body.put(field, value);

        Result result = pack(order.id(), body);

        assertProblem(result, 422, "VALIDATION_FAILED");
        assertThat(result.body().get("errors").get(0).get("field").asString()).isEqualTo(field);
        assertThat(AttachmentStub.calls()).isEmpty();
        assertNotPacked(order.id());
    }

    @Test
    void aMissingPhotoIdAndAWrongTypeAreRefused() throws Exception {
        Ready order = picked();

        assertProblem(pack(order.id(), parcel(Arrays.asList(UUID.randomUUID(), null))), 422, "VALIDATION_FAILED");
        Map<String, Object> body = parcel(List.of());
        body.put("weightGrams", "1250");
        assertProblem(pack(order.id(), body), 400, "MALFORMED_REQUEST");

        assertThat(AttachmentStub.calls()).isEmpty();
        assertNotPacked(order.id());
    }

    /** UC-FULFILLMENT-011 AC 3 and E2; the key is free again after the refusal. */
    @Test
    void aPhotoThatCannotBeUsedStoresNothing() throws Exception {
        Ready order = picked();
        List<UUID> photos = photos(3);
        AttachmentStub.answer(call -> AttachmentStub.validExcept(call, Set.of(photos.get(1))));
        String key = UUID.randomUUID().toString();

        Result result = pack(worker, order.id(), key, parcel(photos));

        assertProblem(result, 422, "INVALID_ATTACHMENT");
        assertThat(result.body().get("errors")).hasSize(1);
        assertThat(result.body().get("errors").get(0).get("field").asString()).isEqualTo("attachmentIds[1]");
        assertNotPacked(order.id());
        assertThat(keysOfOperation("packFulfillmentOrder", workerId)).isZero();
        AttachmentStub.reset();
        assertThat(pack(worker, order.id(), key, parcel(photos)).status()).isEqualTo(200);
    }

    /** UC-FULFILLMENT-011 AC 5 and E3: an error, an incomplete answer and no answer in time. */
    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {"500;{}", "403;{}", "200;[]", "200;{}", "200;not json",
            "200;[{\"attachmentId\":\"00000000-0000-0000-0000-000000000001\",\"valid\":true}]", "0;[]"})
    void withoutAClearAnswerTheOrderStaysPicked(int status, String body) throws Exception {
        Ready order = picked();
        AttachmentStub.answer(call -> {
            if (status == 0) {
                sleep(3_000); // longer than the read timeout of the tests
            }
            return new AttachmentStub.Answer(status == 0 ? 200 : status, body);
        });

        assertProblem(pack(order.id(), parcel(photos(1))), 503, "SERVICE_UNAVAILABLE");

        assertNotPacked(order.id());
    }

    /** UC-FULFILLMENT-011 AC 6, E4: only a PICKED order, and nothing is asked for a request that fails here. */
    @Test
    void onlyAPickedOrderIsPacked() throws Exception {
        Ready order = readyToPick();
        Map<String, Object> body = parcel(photos(1));
        body.put("version", 1);
        assertProblem(pack(order.id(), body), 409, "INVALID_STATE_TRANSITION");
        jdbc.sql("UPDATE fulfillment_order SET status = 'PICKING' WHERE id = ?").param(order.id()).update();
        assertProblem(pack(order.id(), body), 409, "INVALID_STATE_TRANSITION");

        Ready packed = picked();
        assertThat(pack(packed.id(), parcel(List.of())).status()).isEqualTo(200);
        body = parcel(photos(1));
        body.put("version", 3);
        assertProblem(pack(packed.id(), body), 409, "INVALID_STATE_TRANSITION");

        assertThat(AttachmentStub.calls()).isEmpty();
        assertThat(published(packed.id(), PACKED)).hasSize(1);
    }

    /** E5. */
    @Test
    void anOldVersionIsRefused() throws Exception {
        Ready order = picked();
        Map<String, Object> body = parcel(photos(1));
        body.put("version", 1);

        assertProblem(pack(order.id(), body), 409, "CONCURRENT_MODIFICATION");

        assertThat(AttachmentStub.calls()).isEmpty();
        assertNotPacked(order.id());
    }

    /** E7 and E8: scope and roles. */
    @Test
    void onlyStaffOfTheWarehousePack() throws Exception {
        Ready order = picked();
        Map<String, Object> body = parcel(photos(1));
        String elsewhere = staff(UUID.randomUUID(), "WAREHOUSE_WORKER", UUID.randomUUID());
        String admin = staff(UUID.randomUUID(), "ADMIN", warehouseId);

        assertProblem(pack(elsewhere, order.id(), null, body), 404, "RESOURCE_NOT_FOUND");
        assertProblem(pack(UUID.randomUUID(), body), 404, "RESOURCE_NOT_FOUND");
        assertProblem(pack(seller, order.id(), null, body), 403, "ACCESS_DENIED");
        assertProblem(pack(admin, order.id(), null, body), 403, "ACCESS_DENIED");
        assertProblem(pack(null, order.id(), null, body), 401, "UNAUTHENTICATED");

        assertThat(AttachmentStub.calls()).isEmpty();
        assertNotPacked(order.id());
    }

    /** A2: the answer was lost and the request is sent again with its key. */
    @Test
    void aRepeatWithTheSameKeyReturnsTheFirstAnswer() throws Exception {
        Ready order = picked();
        Map<String, Object> body = parcel(photos(2));
        String key = UUID.randomUUID().toString();

        Result first = pack(worker, order.id(), key, body);
        AttachmentStub.answer(call -> new AttachmentStub.Answer(500, "{}"));
        Result repeated = pack(worker, order.id(), key, body);

        assertThat(repeated.status()).isEqualTo(200);
        assertThat(repeated.body()).isEqualTo(first.body());
        assertThat(AttachmentStub.calls()).hasSize(1);
        assertThat(published(order.id(), PACKED)).hasSize(1);
        assertThat(audited(order.id(), PACK_AUDIT)).hasSize(1);
        body.put("weightGrams", 9);
        assertProblem(pack(worker, order.id(), key, body), 422, "IDEMPOTENCY_KEY_REUSED");
    }

    /** No transaction is open while attachment-service is asked: nobody holds a lock of the order table. */
    @Test
    void noTransactionIsOpenDuringTheCall() throws Exception {
        Ready order = picked();
        List<Integer> locks = new CopyOnWriteArrayList<>();
        AttachmentStub.answer(call -> {
            locks.add(jdbc.sql("""
                    SELECT count(*) FROM pg_locks
                    WHERE relation = 'fulfillment_order'::regclass AND pid <> pg_backend_pid()
                    """).query(Integer.class).single());
            return AttachmentStub.validExcept(call, Set.of());
        });

        assertThat(pack(order.id(), parcel(photos(1))).status()).isEqualTo(200);

        assertThat(locks).containsExactly(0);
    }

    private long keysOfOperation(String operation, UUID user) {
        return jdbc.sql("SELECT count(*) FROM idempotency_record WHERE caller_id = ? AND operation = ?")
                .params(user, operation).query(Long.class).single();
    }

    private static List<UUID> uuids(JsonNode array) {
        List<UUID> ids = new ArrayList<>();
        array.forEach(id -> ids.add(UUID.fromString(id.asString())));
        return ids;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
