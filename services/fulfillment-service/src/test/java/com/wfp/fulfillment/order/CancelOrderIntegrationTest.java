package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.wfp.fulfillment.support.TestTokens;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** UC-FULFILLMENT-003. No event starts picking yet, so the statuses from PICKING on are set up with SQL. */
class CancelOrderIntegrationTest extends ReservationTestBase {

    private static final String OPS = "/api/v1/ops/fulfillment-orders";
    private static final String CANCELLED = "fulfillment.FulfillmentOrderCancelled.v1";
    private static final String AUDIT = "FULFILLMENT_ORDER_CANCELLED";
    private static final String NOTE = "Shelf B-07 was empty, staff only remark";

    private final UUID managerId = UUID.randomUUID();
    private final UUID adminId = UUID.randomUUID();
    private final String manager = staff(managerId, "WAREHOUSE_MANAGER", warehouseId);
    private final String admin = staff(adminId, "ADMIN", null);

    /** Criterion 1; A1 does not apply: the warehouse is known. */
    @Test
    void aSellerCancelsAnOrderThatIsReadyForPicking() throws Exception {
        Placed order = ready();

        Result result = cancel(seller, order.id(), "{\"version\":1,\"reason\":\"  Buyer changed their mind \"}");

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.body().get("status").asString()).isEqualTo("CANCELLED");
        assertThat(result.body().get("cancelledByRole").asString()).isEqualTo("SELLER");
        assertThat(result.body().get("cancelledFromStatus").asString()).isEqualTo("READY_FOR_PICKING");
        assertThat(result.body().get("cancellationReason").asString()).isEqualTo("Buyer changed their mind");
        assertThat(result.body().get("version").asLong()).isEqualTo(2);
        assertThat(result.body().propertyNames()).doesNotContain("warehouseId", "pickList", "cancelledBy",
                "cancellationNote", "cancellationReasonCode");

        assertThat(row(order.id())).containsEntry("status", "CANCELLED")
                .containsEntry("cancelled_from_status", "READY_FOR_PICKING").containsEntry("cancelled_by", userId)
                .containsEntry("cancelled_by_role", "SELLER").containsEntry("updated_by", userId)
                .containsEntry("cancellation_reason", "Buyer changed their mind").containsEntry("version", 2L);
        assertThat(row(order.id()).get("cancelled_at")).isNotNull();

        JsonNode event = published(order.id(), CANCELLED).getFirst();
        assertThat(event.get("subject").asString()).isEqualTo(order.id().toString());
        assertThat(event.get("sellerid").asString()).isEqualTo(sellerId.toString());
        JsonNode data = event.get("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("orderId", "orderNumber", "sellerId", "orderType",
                "warehouseId", "previousStatus", "reason", "cancelledByUserId", "cancelledAt");
        assertThat(data.get("previousStatus").asString()).isEqualTo("READY_FOR_PICKING");
        assertThat(data.get("warehouseId").asString()).isEqualTo(warehouseId.toString());
        assertThat(data.get("cancelledByUserId").asString()).isEqualTo(userId.toString());
        assertThat(data.get("cancelledAt").asString())
                .isEqualTo(result.body().get("cancelledAt").asString());

        JsonNode audit = audited(order.id(), AUDIT).getFirst();
        assertThat(audit.get("actorId").asString()).isEqualTo(userId.toString());
        assertThat(audit.get("actorRoles").get(0).asString()).isEqualTo("SELLER");
        assertThat(audit.get("sellerId").asString()).isEqualTo(sellerId.toString());
        assertThat(audit.get("warehouseId").asString()).isEqualTo(warehouseId.toString());
        assertThat(audit.get("resourceType").asString()).isEqualTo("FULFILLMENT_ORDER");
        assertThat(audit.get("details").propertyNames()).containsExactlyInAnyOrder("orderNumber", "previousStatus",
                "reason");
    }

    /** A1, criterion 8, E6: a seller needs no reason, and the hold data goes. */
    @Test
    void aSellerCancelsAnOnHoldOrderWithoutReason() throws Exception {
        Placed order = onHold();

        Result result = cancel(seller, order.id(), "{\"version\":1}");

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.body().propertyNames()).doesNotContain("holdReason", "holdShortages", "heldAt",
                "reservationAttempts", "cancellationReason");
        var row = row(order.id());
        assertThat(row.get("hold_reason")).isNull();
        assertThat(row.get("hold_shortages")).isNull();
        assertThat(row.get("held_at")).isNull();
        JsonNode data = published(order.id(), CANCELLED).getFirst().get("data");
        assertThat(data.propertyNames()).doesNotContain("warehouseId", "reason", "reasonCode");
        assertThat(data.get("previousStatus").asString()).isEqualTo("ON_HOLD");
        assertThat(audited(order.id(), AUDIT).getFirst().has("warehouseId")).isFalse();
    }

    /** A1: a reservation result that arrives after the cancellation is ignored. */
    @Test
    void aLateReservationResultLeavesTheOrderCancelled() throws Exception {
        Placed order = placed(2);
        assertThat(cancel(seller, order.id(), "{\"version\":0}").status()).isEqualTo(200);

        listener.onReservationEvent(envelope(UUID.randomUUID(), RESERVED, order.id(), reserved(order)));

        assertThat(status(order.id())).isEqualTo("CANCELLED");
        assertThat(allocations(order.id())).isZero();
        assertThat(published(order.id(), READY)).isEmpty();
    }

    /** Criteria 2 and 6, E2, BR-2, BR-4. */
    @ParameterizedTest
    @ValueSource(strings = {"PICKING", "PICKED", "PACKED", "SHIPPED"})
    void aSellerCannotCancelOncePickingHasStarted(String status) throws Exception {
        Placed order = ready();
        advance(order.id(), status);

        assertProblem(cancel(seller, order.id(), "{\"version\":1}"), 409, "CANCELLATION_NOT_ALLOWED");

        assertUnchanged(order.id(), status, 1);
    }

    /** Criterion 6, E3, BR-3, BR-4: managers and admins stop at PICKED. */
    @ParameterizedTest
    @ValueSource(strings = {"PICKED", "PACKED", "SHIPPED"})
    void staffCannotCancelAPickedOrder(String status) throws Exception {
        Placed order = ready();
        advance(order.id(), status);

        for (String staff : List.of(manager, admin)) {
            assertProblem(cancelAsStaff(staff, order.id(), staffBody(1, "OTHER", null)), 409,
                    "CANCELLATION_NOT_ALLOWED");
        }

        assertUnchanged(order.id(), status, 1);
    }

    /** E2, E3: an order is cancelled once. */
    @Test
    void aCancelledOrderCannotBeCancelledAgain() throws Exception {
        Placed order = ready();
        assertThat(cancel(seller, order.id(), "{\"version\":1}").status()).isEqualTo(200);

        assertProblem(cancel(seller, order.id(), "{\"version\":2}"), 409, "CANCELLATION_NOT_ALLOWED");
        assertProblem(cancelAsStaff(admin, order.id(), staffBody(2, "OTHER", null)), 409,
                "CANCELLATION_NOT_ALLOWED");

        assertThat(published(order.id(), CANCELLED)).hasSize(1);
        assertThat(audited(order.id(), AUDIT)).hasSize(1);
    }

    /** Criterion 3, A2 and criterion 11: a manager cancels during picking after a short pick. */
    @Test
    void aManagerCancelsAPickingOrderAfterAShortPick() throws Exception {
        Placed order = ready();
        advance(order.id(), "PICKING");
        String outside = staff(UUID.randomUUID(), "WAREHOUSE_MANAGER", UUID.randomUUID());
        String unassigned = staff(UUID.randomUUID(), "WAREHOUSE_MANAGER", null);
        assertProblem(cancelAsStaff(outside, order.id(), staffBody(1, "ITEM_NOT_FOUND", null)), 404,
                "RESOURCE_NOT_FOUND");
        assertProblem(cancelAsStaff(unassigned, order.id(), staffBody(1, "ITEM_NOT_FOUND", null)), 404,
                "RESOURCE_NOT_FOUND");
        assertUnchanged(order.id(), "PICKING", 1);

        Result result = cancelAsStaff(manager, order.id(), staffBody(1, "ITEM_NOT_FOUND", null));

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.body().get("status").asString()).isEqualTo("CANCELLED");
        assertThat(result.body().get("cancelledByRole").asString()).isEqualTo("WAREHOUSE_MANAGER");
        assertThat(result.body().get("cancelledFromStatus").asString()).isEqualTo("PICKING");
        assertThat(result.body().get("cancelledBy").asString()).isEqualTo(managerId.toString());
        assertThat(result.body().get("warehouseId").asString()).isEqualTo(warehouseId.toString());
        assertThat(result.body().get("pickingStartedBy").asString()).isNotBlank();
        assertThat(result.body().get("pickingTaskId").asString()).isNotBlank();
        assertThat(result.body().has("cancellationNote")).isFalse();
        assertThat(published(order.id(), CANCELLED).getFirst().get("data").get("previousStatus").asString())
                .isEqualTo("PICKING");
        assertThat(read(seller, "/" + order.id()).body().get("cancellationReasonCode").asString())
                .isEqualTo("ITEM_NOT_FOUND");
    }

    /** Criterion 12 and BR-6, BR-7 (TL-33): the note is for the staff only. */
    @Test
    void theStaffNoteStaysWithTheStaff() throws Exception {
        Placed order = ready();

        Result result = cancelAsStaff(manager, order.id(), staffBody(1, "SELLER_REQUEST", NOTE));

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.body().get("cancellationNote").asString()).isEqualTo(NOTE);
        assertThat(result.body().get("cancellationReasonCode").asString()).isEqualTo("SELLER_REQUEST");
        assertThat(row(order.id())).containsEntry("cancellation_note", NOTE)
                .containsEntry("cancellation_reason_code", "SELLER_REQUEST").containsEntry("cancelled_by", managerId);

        Result detail = read(seller, "/" + order.id());
        assertThat(detail.body().get("cancellationReasonCode").asString()).isEqualTo("SELLER_REQUEST");
        assertThat(detail.body().get("cancelledByRole").asString()).isEqualTo("WAREHOUSE_MANAGER");
        assertThat(detail.body().toString()).doesNotContain(NOTE, managerId.toString(), "cancellationNote");
        assertThat(read(seller, "").body().toString()).doesNotContain(NOTE, managerId.toString());

        // every event but the audit entry
        assertThat(jdbc.sql("""
                        SELECT payload::text FROM outbox_event WHERE message_key = ?
                        AND event_type <> 'audit.AuditRecorded.v1'
                        """).param(order.id().toString()).query(String.class).list())
                .isNotEmpty().noneMatch(payload -> payload.contains(NOTE));
        JsonNode data = published(order.id(), CANCELLED).getFirst().get("data");
        assertThat(data.get("reasonCode").asString()).isEqualTo("SELLER_REQUEST");
        assertThat(data.propertyNames()).doesNotContain("note", "reason");

        // audit details are never shown to sellers (UC-ACTIVITY-002 BR-3); nothing outside them has the note
        JsonNode audit = audited(order.id(), AUDIT).getFirst();
        assertThat(audit.get("details").get("note").asString()).isEqualTo(NOTE);
        assertThat(audit.get("details").get("reasonCode").asString()).isEqualTo("SELLER_REQUEST");
        assertThat(audit.toString().replace(audit.get("details").toString(), "")).doesNotContain(NOTE);
    }

    /** The staff view of UC-FULFILLMENT-009: the pick list with location codes and unit barcodes is kept. */
    @Test
    void theStaffAnswerHasThePickList() throws Exception {
        UUID product = serializedProduct();
        Result created = create(order(List.of(line(product, 2))));
        UUID id = UUID.fromString(created.body().get("id").asString());
        UUID first = UUID.randomUUID();
        listener.onReservationEvent(envelope(UUID.randomUUID(), RESERVED, id, reserved(id, sellerId, List.of(
                allocation(product, 2, List.of(unit(UUID.randomUUID(), "BC-2"), unit(first, "BC-1")))))));

        Result result = cancelAsStaff(admin, id, staffBody(1, "ITEM_DAMAGED", null));

        assertThat(result.status()).isEqualTo(200);
        JsonNode allocation = result.body().get("pickList").get(0);
        assertThat(allocation.get("locationCode").asString()).isEqualTo("A-01-02");
        assertThat(allocation.get("sku").asString()).isEqualTo("SKU-A");
        assertThat(allocation.get("quantity").asInt()).isEqualTo(2);
        assertThat(allocation.get("units").valueStream().map(u -> u.get("barcode").asString()))
                .containsExactly("BC-1", "BC-2");
        assertThat(allocation.get("units").get(0).get("unitId").asString()).isEqualTo(first.toString());
        assertThat(result.body().get("reservationId").asString()).isNotBlank();
        assertThat(result.body().get("cancelledByRole").asString()).isEqualTo("ADMIN");
        assertThat(read(seller, "/" + id).body().toString()).doesNotContain("BC-1", "A-01-02");
    }

    /** Criterion 4, E5, BR-3: orders without a warehouse are for admins only. */
    @ParameterizedTest
    @CsvSource({"ON_HOLD", "AWAITING_RESERVATION"})
    void onlyAnAdminCancelsAnOrderWithoutWarehouse(String status) throws Exception {
        Placed order = status.equals("ON_HOLD") ? onHold() : placed(2);
        long version = version(order.id());

        assertProblem(cancelAsStaff(manager, order.id(), staffBody(version, "ADDRESS_ISSUE", null)), 404,
                "RESOURCE_NOT_FOUND");
        assertUnchanged(order.id(), status, version);

        Result result = cancelAsStaff(admin, order.id(), staffBody(version, "ADDRESS_ISSUE", null));

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.body().get("cancelledFromStatus").asString()).isEqualTo(status);
        assertThat(result.body().get("pickList").isEmpty()).isTrue();
        assertThat(result.body().propertyNames()).doesNotContain("warehouseId", "holdReason", "holdShortages");
        assertThat(row(order.id()).get("hold_reason")).isNull();
        assertThat(published(order.id(), CANCELLED).getFirst().get("data").has("warehouseId")).isFalse();
    }

    /** Criterion 5, E1, BR-1: a return-to-seller order is never cancelled. */
    @Test
    void nobodyCancelsAReturnToSellerOrder() throws Exception {
        Placed order = ready();
        jdbc.sql("""
                UPDATE fulfillment_order SET order_type = 'RETURN_TO_SELLER', quarantine_lot_id = ?,
                    order_number = replace(order_number, 'FO-', 'RS-'), external_order_reference = NULL,
                    sales_channel = NULL, reservation_id = NULL
                WHERE id = ?
                """).params(UUID.randomUUID(), order.id()).update();

        assertProblem(cancel(seller, order.id(), "{\"version\":1}"), 409, "CANCELLATION_NOT_ALLOWED");
        assertProblem(cancelAsStaff(manager, order.id(), staffBody(1, "OTHER", null)), 409,
                "CANCELLATION_NOT_ALLOWED");
        assertProblem(cancelAsStaff(admin, order.id(), staffBody(1, "OTHER", null)), 409,
                "CANCELLATION_NOT_ALLOWED");

        assertUnchanged(order.id(), "READY_FOR_PICKING", 1);
    }

    /** Criterion 7, E4, BR-8. */
    @Test
    void aStaleVersionChangesNothing() throws Exception {
        Placed order = ready();

        assertProblem(cancel(seller, order.id(), "{\"version\":0}"), 409, "CONCURRENT_MODIFICATION");
        assertProblem(cancelAsStaff(manager, order.id(), staffBody(2, "OTHER", null)), 409,
                "CONCURRENT_MODIFICATION");

        assertUnchanged(order.id(), "READY_FOR_PICKING", 1);
    }

    /** UC-FULFILLMENT-003: ADMIN wins if the caller has several roles; the seller path stays limited to own orders. */
    @Test
    void anAdminRoleWins() throws Exception {
        Placed order = ready();
        String both = "Bearer " + TestTokens.token(adminId.toString(), List.of("WAREHOUSE_MANAGER", "ADMIN"), null,
                List.of());

        assertThat(cancelAsStaff(both, order.id(), staffBody(1, "OTHER", null)).body().get("cancelledByRole")
                .asString()).isEqualTo("ADMIN");

        Placed other = ready();
        String sellingAdmin = token(userId, sellerId, "SELLER", "ADMIN");
        assertThat(cancel(sellingAdmin, other.id(), "{\"version\":1}").body().get("cancelledByRole").asString())
                .isEqualTo("ADMIN");
    }

    /** E6 and TL-1, seller path. */
    @Test
    void validatesTheSellerRequest() throws Exception {
        Placed order = ready();

        for (String body : List.of("{}", "{\"version\":1,\"reason\":\"" + "x".repeat(1001) + "\"}",
                "{\"version\":1,\"reason\":\"a\\u0000\"}")) {
            assertProblem(cancel(seller, order.id(), body), 422, "VALIDATION_FAILED");
        }
        assertProblem(cancel(seller, order.id(), "{\"version\":"), 400, "MALFORMED_REQUEST");
        assertProblem(cancel(seller, order.id(), "{\"version\":\"1\"}"), 400, "MALFORMED_REQUEST");
        assertUnchanged(order.id(), "READY_FOR_PICKING", 1);

        String longest = "x".repeat(1000);
        assertThat(cancel(seller, order.id(), "{\"version\":1,\"reason\":\"" + longest + "\"}").status())
                .isEqualTo(200);
        assertThat(row(order.id())).containsEntry("cancellation_reason", longest);
    }

    /** Criterion 10, E6 and TL-1, ops path. */
    @Test
    void validatesTheStaffRequest() throws Exception {
        Placed order = ready();

        for (String body : List.of("{\"version\":1}", "{\"reasonCode\":\"OTHER\"}",
                staffBody(1, "NOT_ARRIVED", null), staffBody(1, "LOST", null),
                staffBody(1, "OTHER", "x".repeat(1001)),
                "{\"version\":1,\"reasonCode\":\"OTHER\",\"reason\":\"free text\"}")) {
            assertProblem(cancelAsStaff(manager, order.id(), body), 422, "VALIDATION_FAILED");
        }
        assertProblem(cancelAsStaff(manager, order.id(), "{\"version\":1,\"reasonCode\":2}"), 400,
                "MALFORMED_REQUEST");
        assertProblem(cancelAsStaff(manager, order.id(), "{\"version\":"), 400, "MALFORMED_REQUEST");
        assertUnchanged(order.id(), "READY_FOR_PICKING", 1);
    }

    /** E5 and E8, criteria 9, 13 and 14: who may call which path, before the body is looked at. */
    @Test
    void refusesTheWrongCallers() throws Exception {
        Placed order = ready();
        String body = "{\"version\":1}";
        String staffBody = staffBody(1, "OTHER", null);
        String worker = staff(UUID.randomUUID(), "WAREHOUSE_WORKER", warehouseId);
        String otherSeller = token(UUID.randomUUID(), UUID.randomUUID(), "SELLER");

        assertProblem(cancel(null, order.id(), body), 401, "UNAUTHENTICATED");
        assertProblem(cancel("Bearer not-a-token", order.id(), body), 401, "UNAUTHENTICATED");
        assertProblem(cancelAsStaff(null, order.id(), staffBody), 401, "UNAUTHENTICATED");
        for (String caller : List.of(manager, admin, worker)) {
            assertProblem(cancel(caller, order.id(), body), 403, "ACCESS_DENIED");
            assertProblem(cancel(caller, order.id(), "{}"), 403, "ACCESS_DENIED");
        }
        for (String caller : List.of(seller, worker)) {
            assertProblem(cancelAsStaff(caller, order.id(), staffBody), 403, "ACCESS_DENIED");
            assertProblem(cancelAsStaff(caller, order.id(), "{}"), 403, "ACCESS_DENIED");
        }
        assertProblem(cancel(otherSeller, order.id(), body), 404, "RESOURCE_NOT_FOUND");
        assertProblem(cancel(seller, UUID.randomUUID(), body), 404, "RESOURCE_NOT_FOUND");
        assertProblem(cancelAsStaff(admin, UUID.randomUUID(), staffBody), 404, "RESOURCE_NOT_FOUND");
        assertThat(send(ORDERS + "/not-a-uuid/cancel", seller, body, null).status()).isEqualTo(400);

        assertUnchanged(order.id(), "READY_FOR_PICKING", 1);
    }

    /** api-conventions section 7: the optional Idempotency-Key replays the answer of both paths. */
    @Test
    void aReplayWithTheSameKeyCancelsOnce() throws Exception {
        Placed own = ready();
        String key = UUID.randomUUID().toString();
        Result first = send(ORDERS + "/" + own.id() + "/cancel", seller, "{\"version\":1}", key);
        Result second = send(ORDERS + "/" + own.id() + "/cancel", seller, "{\"version\":1}", key);
        assertThat(second.status()).isEqualTo(200);
        assertThat(second.body()).isEqualTo(first.body());
        assertThat(published(own.id(), CANCELLED)).hasSize(1);
        assertProblem(send(ORDERS + "/" + own.id() + "/cancel", seller, "{\"version\":2}", key), 422,
                "IDEMPOTENCY_KEY_REUSED");

        Placed other = ready();
        String staffKey = UUID.randomUUID().toString();
        String path = OPS + "/" + other.id() + "/cancel";
        assertProblem(send(path, manager, staffBody(0, "OTHER", NOTE), staffKey), 409, "CONCURRENT_MODIFICATION");
        Result staffFirst = send(path, manager, staffBody(1, "OTHER", NOTE), staffKey);
        Result staffSecond = send(path, manager, staffBody(1, "OTHER", NOTE), staffKey);
        assertThat(staffSecond.status()).isEqualTo(200);
        assertThat(staffSecond.body()).isEqualTo(staffFirst.body());
        assertThat(audited(other.id(), AUDIT)).hasSize(1);
    }

    /** ADR-0006: without its outbox rows the cancellation does not happen. */
    @Test
    void theCancellationAndItsEventsAreOneTransaction() throws Exception {
        Placed order = ready();
        executeAsOwner("""
                CREATE FUNCTION refuse_audit() RETURNS trigger LANGUAGE plpgsql AS
                $$ BEGIN RAISE EXCEPTION 'refused by the test'; END $$;
                CREATE TRIGGER refuse_audit BEFORE INSERT ON outbox_event FOR EACH ROW
                WHEN (NEW.event_type = 'audit.AuditRecorded.v1') EXECUTE FUNCTION refuse_audit()
                """);
        try {
            assertProblem(cancel(seller, order.id(), "{\"version\":1}"), 500, "INTERNAL_ERROR");
        } finally {
            executeAsOwner("DROP TRIGGER refuse_audit ON outbox_event; DROP FUNCTION refuse_audit()");
        }
        assertUnchanged(order.id(), "READY_FOR_PICKING", 1);
    }

    private Placed ready() throws Exception {
        Placed order = placed(2);
        listener.onReservationEvent(envelope(UUID.randomUUID(), RESERVED, order.id(), reserved(order)));
        return order;
    }

    /** What the picking, packing and shipping use cases will write; the version stays. */
    private void advance(UUID orderId, String status) {
        String columns = "status = '" + status + "', picking_task_id = gen_random_uuid(), "
                + "picking_started_at = now(), picking_started_by = gen_random_uuid()";
        if (!status.equals("PICKING")) {
            columns += ", picked_at = now(), picked_by = gen_random_uuid()";
        }
        if (status.equals("PACKED") || status.equals("SHIPPED")) {
            columns += ", packed_at = now(), packed_by = gen_random_uuid(), parcel_weight_grams = 1, "
                    + "parcel_length_mm = 1, parcel_width_mm = 1, parcel_height_mm = 1";
        }
        if (status.equals("SHIPPED")) {
            columns += ", carrier = 'Post', tracking_number = 'T1', shipped_at = now(), shipped_by = gen_random_uuid()";
        }
        jdbc.sql("UPDATE fulfillment_order SET " + columns + " WHERE id = ?").param(orderId).update();
    }

    private static String staff(UUID user, String role, UUID warehouse) {
        return "Bearer " + TestTokens.token(user.toString(), List.of(role), null,
                warehouse == null ? null : List.of(warehouse.toString()));
    }

    private String staffBody(long version, String reasonCode, String note) {
        return json.writeValueAsString(note == null ? Map.of("version", version, "reasonCode", reasonCode)
                : Map.of("version", version, "reasonCode", reasonCode, "note", note));
    }

    private Result cancel(String authorization, UUID orderId, String body) throws Exception {
        return send(ORDERS + "/" + orderId + "/cancel", authorization, body, null);
    }

    private Result cancelAsStaff(String authorization, UUID orderId, String body) throws Exception {
        return send(OPS + "/" + orderId + "/cancel", authorization, body, null);
    }

    private Result send(String path, String authorization, String body, String key) throws Exception {
        var request = post(path).contentType("application/json").content(body);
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

    private static void assertProblem(Result result, int status, String code) {
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.body().get("code").asString()).isEqualTo(code);
    }

    private void assertUnchanged(UUID orderId, String status, long version) {
        assertThat(row(orderId)).containsEntry("status", status).containsEntry("version", version);
        assertThat(row(orderId).get("cancelled_at")).isNull();
        assertThat(published(orderId, CANCELLED)).isEmpty();
        assertThat(audited(orderId, AUDIT)).isEmpty();
    }
}
