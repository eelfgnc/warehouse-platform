package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/**
 * UC-FULFILLMENT-009. Every test has warehouses of its own, so that what a worker or manager sees is exactly what the
 * test made; admin requests are narrowed to the test's seller. Nothing produces the steps after PICKING yet, so they
 * are set up with SQL.
 */
class StaffOrderViewIntegrationTest extends TaskStartedTestBase {

    @Autowired TaskListener tasks;

    private final String worker = staff(workerId, "WAREHOUSE_WORKER", warehouseId);
    private final String manager = staff(UUID.randomUUID(), "WAREHOUSE_MANAGER", warehouseId);
    private final String admin = staff(UUID.randomUUID(), "ADMIN");

    /** Criterion 1, BR-1, E1. */
    @Test
    void staffSeeTheOrdersOfTheirWarehousesOnly() throws Exception {
        Placed own = ready();
        UUID otherWarehouse = UUID.randomUUID();
        Placed other = ready();
        move(other.id(), otherWarehouse);

        for (String caller : List.of(worker, manager)) {
            assertThat(ids(list(caller, ""))).containsExactly(own.id());
            assertThat(ops(caller, "/" + own.id()).status()).isEqualTo(200);
            assertProblem(ops(caller, "/" + other.id()), 404, "RESOURCE_NOT_FOUND");
        }
        assertProblem(ops(worker, "/" + UUID.randomUUID()), 404, "RESOURCE_NOT_FOUND");
        String both = staff(UUID.randomUUID(), "WAREHOUSE_WORKER", warehouseId, otherWarehouse);
        assertThat(ids(list(both, ""))).containsExactly(other.id(), own.id());
        assertThat(ids(list(both, "?warehouseId=" + otherWarehouse))).containsExactly(other.id());
        assertThat(ids(list(admin, "?sellerId=" + sellerId))).containsExactly(other.id(), own.id());
        assertThat(ops(admin, "/" + other.id()).status()).isEqualTo(200);
        assertThat(ids(list(admin, "?warehouseId=" + otherWarehouse))).containsExactly(other.id());
    }

    /** Criteria 2 and 3, A2, A3. */
    @Test
    void aForeignWarehouseOrAnEmptyScopeGivesAnEmptyPage() throws Exception {
        Placed order = ready();
        UUID elsewhere = UUID.randomUUID();

        Result foreign = list(staff(workerId, "WAREHOUSE_WORKER", elsewhere), "?warehouseId=" + warehouseId);
        String nowhere = staff(workerId, "WAREHOUSE_WORKER");
        for (Result result : List.of(foreign, list(worker, "?warehouseId=" + elsewhere), list(nowhere, ""),
                list(nowhere, "?warehouseId=" + warehouseId))) {
            assertThat(result.status()).isEqualTo(200);
            assertThat(result.body().get("content")).isEmpty();
            assertThat(result.body().get("page").get("totalElements").asInt()).isZero();
        }
        assertProblem(ops(nowhere, "/" + order.id()), 404, "RESOURCE_NOT_FOUND");
    }

    /** Criterion 4, A1: orders without a warehouse are for admins only. */
    @ParameterizedTest
    @ValueSource(strings = {"AWAITING_RESERVATION", "ON_HOLD"})
    void anOrderWithoutWarehouseIsForAdminsOnly(String status) throws Exception {
        Placed order = status.equals("ON_HOLD") ? onHold() : placed(2);

        for (String caller : List.of(worker, manager)) {
            assertThat(ids(list(caller, "?sellerId=" + sellerId))).isEmpty();
            assertThat(ids(list(caller, "?status=" + status))).isEmpty();
            assertProblem(ops(caller, "/" + order.id()), 404, "RESOURCE_NOT_FOUND");
        }
        Result listed = list(admin, "?sellerId=" + sellerId + "&status=" + status);
        assertThat(ids(listed)).containsExactly(order.id());
        assertThat(listed.body().get("content").get(0).propertyNames())
                .doesNotContain("warehouseId", "readyForPickingAt");
        Result detail = ops(admin, "/" + order.id());
        assertThat(detail.status()).isEqualTo(200);
        assertThat(detail.body().get("pickList")).isEmpty();
        assertThat(detail.body().propertyNames()).doesNotContain("warehouseId", "parcel");
        assertThat(detail.body().has("holdShortages")).isEqualTo(status.equals("ON_HOLD"));
        // the role that wins: an admin who is also a worker is not limited
        assertThat(ops(staff(UUID.randomUUID(), "ADMIN"), "/" + order.id()).status()).isEqualTo(200);
    }

    /** Step 4 and BR-4: the fields of a summary; of the recipient only the country. */
    @Test
    void aSummaryHasTheCountsAndNoPersonalData() throws Exception {
        UUID first = product();
        UUID second = product();
        Result created = create(order(List.of(line(first, 2), line(second, 3))));
        UUID id = UUID.fromString(created.body().get("id").asString());
        listener.onReservationEvent(envelope(UUID.randomUUID(), RESERVED, id, reserved(id, sellerId,
                List.of(allocation(first, 2, List.of()), allocation(second, 3, List.of())))));

        Result result = list(worker, "");

        JsonNode row = result.body().get("content").get(0);
        assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "orderNumber", "type", "status", "sellerId",
                "warehouseId", "externalOrderReference", "lineCount", "totalQuantity", "recipient", "createdAt",
                "readyForPickingAt", "updatedAt", "version");
        assertThat(row.get("sellerId").asString()).isEqualTo(sellerId.toString());
        assertThat(row.get("warehouseId").asString()).isEqualTo(warehouseId.toString());
        assertThat(row.get("lineCount").asInt()).isEqualTo(2);
        assertThat(row.get("totalQuantity").asInt()).isEqualTo(5);
        assertThat(row.get("recipient").propertyNames()).containsExactly("country");
        assertThat(row.get("version").asInt()).isEqualTo(1);
        assertThat(result.body().toString()).doesNotContain(PERSONAL.toArray(String[]::new));
        assertThat(result.body().get("page").get("size").asInt()).isEqualTo(20);
    }

    /** Criterion 5: pick list with location codes and barcodes, recipient and the started task. */
    @Test
    void theDetailHasThePickListAndTheStartedTask() throws Exception {
        UUID product = serializedProduct();
        Result created = create(order(List.of(line(product, 2))));
        UUID id = UUID.fromString(created.body().get("id").asString());
        listener.onReservationEvent(envelope(UUID.randomUUID(), RESERVED, id, reserved(id, sellerId,
                List.of(allocation(product, 2, List.of(unit(UUID.randomUUID(), "IU0000000002"),
                        unit(UUID.randomUUID(), "IU0000000001")))))));
        Map<String, Object> task = task(id);
        tasks.onTaskEvent(taskEvent(UUID.randomUUID(), task));

        JsonNode body = ops(worker, "/" + id).body();

        assertThat(body.get("status").asString()).isEqualTo("PICKING");
        assertThat(body.get("sellerId").asString()).isEqualTo(sellerId.toString());
        assertThat(body.get("warehouseId").asString()).isEqualTo(warehouseId.toString());
        assertThat(body.get("recipient").toString()).contains(NAME, PHONE, EMAIL, LINE1);
        JsonNode pick = body.get("pickList").get(0);
        assertThat(pick.get("locationCode").asString()).isEqualTo("A-01-02");
        assertThat(pick.get("units")).extracting(unit -> unit.get("barcode").asString())
                .containsExactly("IU0000000001", "IU0000000002");
        assertThat(body.get("pickingTaskId").asString()).isEqualTo(task.get("taskId").toString());
        assertThat(body.get("pickingStartedBy").asString()).isEqualTo(workerId.toString());
        assertThat(body.get("pickingStartedAt").asString()).startsWith("2026-12-24T11:00:00");
        assertThat(body.propertyNames()).doesNotContain("parcel", "pickedBy", "packedBy", "shippedBy",
                "quarantineLotId");
    }

    /** Criterion 5, after packing and shipping: parcel, photos in position order and who did the steps. */
    @Test
    void theDetailHasTheParcelAndTheActorsOfTheLaterSteps() throws Exception {
        Placed order = ready();
        UUID picker = UUID.randomUUID();
        UUID packer = UUID.randomUUID();
        UUID shipper = UUID.randomUUID();
        pack(order.id(), picker, packer);
        UUID firstPhoto = UUID.randomUUID();
        UUID secondPhoto = UUID.randomUUID();
        for (var photo : List.of(Map.entry(secondPhoto, 2), Map.entry(firstPhoto, 1))) {
            jdbc.sql("""
                    INSERT INTO parcel_attachment (order_id, attachment_id, seller_id, position) VALUES (?, ?, ?, ?)
                    """).params(order.id(), photo.getKey(), sellerId, photo.getValue()).update();
        }

        JsonNode packed = ops(worker, "/" + order.id()).body();

        JsonNode parcel = packed.get("parcel");
        assertThat(parcel.get("weightGrams").asInt()).isEqualTo(1200);
        assertThat(parcel.get("lengthMm").asInt()).isEqualTo(300);
        assertThat(parcel.get("widthMm").asInt()).isEqualTo(200);
        assertThat(parcel.get("heightMm").asInt()).isEqualTo(100);
        assertThat(parcel.get("attachmentIds")).extracting(JsonNode::asString)
                .containsExactly(firstPhoto.toString(), secondPhoto.toString());
        assertThat(packed.get("pickedBy").asString()).isEqualTo(picker.toString());
        assertThat(packed.get("packedBy").asString()).isEqualTo(packer.toString());
        assertThat(packed.has("shippedBy")).isFalse();

        jdbc.sql("""
                UPDATE fulfillment_order SET status = 'SHIPPED', carrier = 'Post', tracking_number = 'T1',
                    shipped_at = now(), shipped_by = ? WHERE id = ?
                """).params(shipper, order.id()).update();
        JsonNode shipped = ops(worker, "/" + order.id()).body();

        assertThat(shipped.get("shippedBy").asString()).isEqualTo(shipper.toString());
        assertThat(shipped.get("carrier").asString()).isEqualTo("Post");
        assertThat(shipped.get("trackingNumber").asString()).isEqualTo("T1");
    }

    /** Step 5: a return-to-seller order names its quarantine lot. */
    @Test
    void theDetailOfAReturnOrderNamesItsLot() throws Exception {
        Placed order = ready();
        UUID lot = UUID.randomUUID();
        jdbc.sql("""
                UPDATE fulfillment_order SET order_type = 'RETURN_TO_SELLER', quarantine_lot_id = ?,
                    order_number = replace(order_number, 'FO-', 'RS-'), external_order_reference = NULL,
                    sales_channel = NULL, reservation_id = NULL, created_by = NULL
                WHERE id = ?
                """).params(lot, order.id()).update();

        assertThat(ops(worker, "/" + order.id()).body().get("quarantineLotId").asString()).isEqualTo(lot.toString());
        assertThat(ids(list(worker, "?type=RETURN_TO_SELLER"))).containsExactly(order.id());
        assertThat(ids(list(worker, "?type=STANDARD"))).isEmpty();
    }

    /** Criterion 6, A4: the filters. */
    @Test
    void filtersByStatusAndSearch() throws Exception {
        Placed ready = ready();
        Placed packed = ready();
        pack(packed.id(), UUID.randomUUID(), UUID.randomUUID());
        jdbc.sql("UPDATE fulfillment_order SET external_order_reference = ? WHERE id = ?")
                .params("Ref-" + ready.id(), ready.id()).update();
        String number = (String) row(packed.id()).get("order_number");

        assertThat(ids(list(worker, "?status=PACKED"))).containsExactly(packed.id());
        assertThat(ids(list(worker, "?status=PACKED&status=READY_FOR_PICKING")))
                .containsExactly(packed.id(), ready.id());
        assertThat(ids(list(worker, "?status="))).containsExactly(packed.id(), ready.id());
        assertThat(ids(list(worker, "?q=" + number.toLowerCase()))).containsExactly(packed.id());
        assertThat(ids(list(worker, "?q=Ref-" + ready.id()))).containsExactly(ready.id());
        assertThat(ids(list(worker, "?q=ref-" + ready.id()))).isEmpty();
        assertThat(ids(list(worker, "?q=" + number.substring(0, 6)))).isEmpty();
        assertThat(ids(list(worker, "?sellerId=" + UUID.randomUUID()))).isEmpty();
        // a search does not reach outside the scope
        assertThat(ids(list(staff(workerId, "WAREHOUSE_WORKER", UUID.randomUUID()), "?q=" + number))).isEmpty();
    }

    /** BR-5. */
    @Test
    void pagesAndSortsByCreation() throws Exception {
        Placed first = ready();
        Placed second = ready();
        Placed third = ready();

        assertThat(ids(list(worker, ""))).containsExactly(third.id(), second.id(), first.id());
        assertThat(ids(list(worker, "?sort=createdAt,asc"))).containsExactly(first.id(), second.id(), third.id());
        Result page = list(worker, "?page=1&size=2");
        assertThat(ids(page)).containsExactly(first.id());
        assertThat(page.body().get("page").get("totalElements").asInt()).isEqualTo(3);
        assertThat(page.body().get("page").get("totalPages").asInt()).isEqualTo(2);
    }

    /** E2. */
    @ParameterizedTest
    @ValueSource(strings = {"?status=LOST", "?type=OTHER", "?warehouseId=x", "?sellerId=x", "?page=-1", "?size=0",
            "?size=101", "?sort=updatedAt,desc", "?q=%00", "/not-a-uuid"})
    void rejectsAnInvalidParameter(String path) throws Exception {
        assertProblem(ops(worker, path), 400, "VALIDATION_FAILED");
    }

    /** E3 and criteria 7 to 9: sellers and services get 403, also with a bad parameter. */
    @Test
    void refusesTheWrongCallers() throws Exception {
        Placed order = ready();
        for (String path : List.of("", "/" + order.id(), "?size=0", "/not-a-uuid")) {
            assertProblem(ops(seller, path), 403, "ACCESS_DENIED");
            assertProblem(ops(staff(UUID.randomUUID(), "SERVICE"), path), 403, "ACCESS_DENIED");
            assertProblem(ops(null, path), 401, "UNAUTHENTICATED");
            assertProblem(ops("Bearer nonsense", path), 401, "UNAUTHENTICATED");
        }
    }

    private void move(UUID orderId, UUID warehouse) {
        jdbc.sql("UPDATE fulfillment_order SET warehouse_id = ? WHERE id = ?").params(warehouse, orderId).update();
    }

    /** What the picking and packing use cases will write. */
    private void pack(UUID orderId, UUID picker, UUID packer) {
        jdbc.sql("""
                UPDATE fulfillment_order SET status = 'PACKED', picked_at = now(), picked_by = ?, packed_at = now(),
                    packed_by = ?, parcel_weight_grams = 1200, parcel_length_mm = 300, parcel_width_mm = 200,
                    parcel_height_mm = 100
                WHERE id = ?
                """).params(picker, packer, orderId).update();
    }

    private Result ops(String authorization, String path) throws Exception {
        var request = get(URI.create(OPS + path));
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        var response = mvc.perform(request).andReturn().getResponse();
        String content = response.getContentAsString();
        return new Result(response.getStatus(), content.isEmpty() ? null : json.readTree(content), null);
    }

    private Result list(String authorization, String query) throws Exception {
        return ops(authorization, query);
    }

    private static List<UUID> ids(Result result) {
        assertThat(result.status()).isEqualTo(200);
        List<UUID> ids = new ArrayList<>();
        result.body().get("content").forEach(row -> ids.add(UUID.fromString(row.get("id").asString())));
        return ids;
    }

    private static void assertProblem(Result result, int status, String code) {
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.body().get("code").asString()).isEqualTo(code);
    }
}
