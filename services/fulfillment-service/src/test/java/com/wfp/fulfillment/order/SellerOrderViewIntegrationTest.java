package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/**
 * UC-FULFILLMENT-002. The later steps do not exist yet, so their states are written to the database directly, within
 * the constraints of the data model.
 */
@ExtendWith(OutputCaptureExtension.class)
class SellerOrderViewIntegrationTest extends OrderTestBase {

    private static final UUID STAFF = UUID.randomUUID();
    private static final UUID WAREHOUSE = UUID.randomUUID();
    private static final UUID RESERVATION = UUID.randomUUID();

    private JsonNode newOrder(String reference) throws Exception {
        var body = order(List.of(line(product(), 2)));
        body.put("externalOrderReference", reference);
        Result result = create(body);
        assertThat(result.status()).isEqualTo(201);
        return result.body();
    }

    private static String id(JsonNode order) {
        return order.get("id").asString();
    }

    private void set(JsonNode order, String assignments) {
        jdbc.sql("UPDATE fulfillment_order SET " + assignments + " WHERE id = ?::uuid").param(id(order)).update();
    }

    private JsonNode detail(JsonNode order) throws Exception {
        Result result = read(seller, "/" + id(order));
        assertThat(result.status()).isEqualTo(200);
        return result.body();
    }

    private List<String> numbers(String authorization, String query) throws Exception {
        Result result = read(authorization, query);
        assertThat(result.status()).as(query).isEqualTo(200);
        return result.body().get("content").valueStream().map(o -> o.get("orderNumber").asString()).toList();
    }

    private static String number(JsonNode order) {
        return order.get("orderNumber").asString();
    }

    private String picked() {
        return "warehouse_id = '" + WAREHOUSE + "', reservation_id = '" + RESERVATION + "', "
                + "ready_for_picking_at = now(), picking_task_id = gen_random_uuid(), picking_started_at = now(), "
                + "picking_started_by = '" + STAFF + "', picked_at = now(), picked_by = '" + STAFF + "'";
    }

    private String packed() {
        return picked() + ", packed_at = now(), packed_by = '" + STAFF + "', parcel_weight_grams = 500, "
                + "parcel_length_mm = 100, parcel_width_mm = 100, parcel_height_mm = 100";
    }

    /** UC-FULFILLMENT-002 main flow: the list summary has exactly the fields of the decision in issue #96. */
    @Test
    void listsSummariesNewestFirst(CapturedOutput output) throws Exception {
        JsonNode older = newOrder("A");
        JsonNode newer = newOrder("B");

        JsonNode page = read(seller, "").body();

        assertThat(page.get("page").get("size").asInt()).isEqualTo(20);
        assertThat(page.get("page").get("totalElements").asInt()).isEqualTo(2);
        assertThat(numbers(seller, "")).containsExactly(number(newer), number(older));
        assertThat(numbers(seller, "?sort=createdAt,asc")).containsExactly(number(older), number(newer));
        assertThat(numbers(seller, "?size=1&page=1")).containsExactly(number(older));
        assertThat(numbers(seller, "?size=1&page=5")).isEmpty();
        JsonNode first = page.get("content").get(0);
        assertThat(first.propertyNames()).containsExactlyInAnyOrder("id", "orderNumber", "type", "status",
                "externalOrderReference", "salesChannel", "recipient", "lineCount", "createdAt", "updatedAt",
                "version");
        assertThat(first.get("recipient").propertyNames()).containsExactlyInAnyOrder("name", "country");
        assertThat(first.get("lineCount").asInt()).isEqualTo(1);
        assertThat(page.toString()).doesNotContain(PHONE, EMAIL, LINE1);
        assertThat(output.getAll()).doesNotContain(PERSONAL);
    }

    /** UC-FULFILLMENT-002 criteria 1 and 2 (E1, BR-2). */
    @Test
    void aSellerSeesOwnOrdersOnly() throws Exception {
        JsonNode mine = newOrder("A");
        UUID otherSeller = UUID.randomUUID();
        String other = token(UUID.randomUUID(), otherSeller, "SELLER");

        assertThat(numbers(other, "")).isEmpty();
        assertThat(numbers(other, "?sellerId=" + sellerId)).isEmpty();
        assertThat(numbers(seller, "?sellerId=" + otherSeller)).containsExactly(number(mine));
        assertThat(numbers(seller, "?sellerId=ignored-for-sellers")).containsExactly(number(mine));
        for (String path : List.of("/" + id(mine), "/" + UUID.randomUUID())) {
            Result result = read(other, path);
            assertThat(result.status()).isEqualTo(404);
            assertThat(result.body().get("code").asString()).isEqualTo("RESOURCE_NOT_FOUND");
        }
    }

    /** UC-FULFILLMENT-002 criterion 10 (A1). */
    @Test
    void anAdminSeesAllOrdersAndFiltersBySeller() throws Exception {
        JsonNode mine = newOrder("A");
        String admin = token(UUID.randomUUID(), null, "ADMIN");

        assertThat(numbers(admin, "?sellerId=" + sellerId)).containsExactly(number(mine));
        assertThat(numbers(admin, "?sellerId=" + UUID.randomUUID())).isEmpty();
        assertThat(numbers(admin, "?size=100")).contains(number(mine));
        Result detail = read(admin, "/" + id(mine));
        assertThat(detail.status()).isEqualTo(200);
        assertThat(detail.body()).isEqualTo(mine);
        assertThat(read(admin, "?sellerId=nonsense").status()).isEqualTo(400);
    }

    /** UC-FULFILLMENT-002 criteria 8 and 9 (A2, A3, BR-3, BR-7). */
    @Test
    void filtersTheList() throws Exception {
        JsonNode first = newOrder("REF-1");
        JsonNode second = newOrder("REF-1");
        JsonNode third = newOrder("REF-10");
        set(third, "status = 'ON_HOLD', hold_reason = 'INSUFFICIENT_STOCK', held_at = now()");
        set(second, "status = 'SHIPPED', " + packed() + ", carrier = 'Post', tracking_number = 'T1', "
                + "shipped_at = now(), shipped_by = '" + STAFF + "'");
        String returnNumber = returnOrder();

        assertThat(numbers(seller, "?q=" + number(first).toLowerCase())).containsExactly(number(first));
        assertThat(numbers(seller, "?q=REF-1")).containsExactlyInAnyOrder(number(first), number(second));
        assertThat(numbers(seller, "?q=REF")).isEmpty();
        assertThat(numbers(seller, "?q=ref-1")).isEmpty();
        assertThat(numbers(seller, "?status=ON_HOLD&status=AWAITING_RESERVATION"))
                .containsExactlyInAnyOrder(number(first), number(third));
        assertThat(numbers(seller, "?type=RETURN_TO_SELLER")).containsExactly(returnNumber);
        assertThat(numbers(seller, "?type=STANDARD&status=")).hasSize(3);

        String from = second.get("createdAt").asString();
        String to = third.get("createdAt").asString();
        assertThat(numbers(seller, "?type=STANDARD&createdFrom=" + from))
                .containsExactly(number(third), number(second));
        assertThat(numbers(seller, "?type=STANDARD&createdTo=" + to)).containsExactly(number(second), number(first));
    }

    private String returnOrder() {
        UUID orderId = UUID.randomUUID();
        String number = "RS-%08d".formatted(jdbc.sql("SELECT nextval('fulfillment_order_number_seq')")
                .query(Long.class).single());
        jdbc.sql("""
                INSERT INTO fulfillment_order (id, order_number, seller_id, order_type, status, quarantine_lot_id,
                                               warehouse_id, ready_for_picking_at)
                VALUES (?, ?, ?, 'RETURN_TO_SELLER', 'READY_FOR_PICKING', gen_random_uuid(), ?, now())
                """).params(orderId, number, sellerId, WAREHOUSE).update();
        jdbc.sql("""
                INSERT INTO fulfillment_order_recipient (order_id, seller_id, name, phone, email, address_line1, city,
                                                         country)
                VALUES (?, ?, 'Return Desk', '+15550100100', 'returns@example.test', '2 Imaginary Lane', 'Town', 'US')
                """).params(orderId, sellerId).update();
        return number;
    }

    /** UC-FULFILLMENT-002 criterion 4. */
    @Test
    void anOnHoldOrderShowsWhy() throws Exception {
        JsonNode order = newOrder("A");
        UUID product = UUID.randomUUID();
        set(order, "status = 'ON_HOLD', hold_reason = 'INSUFFICIENT_STOCK', held_at = now(), reservation_attempts = 2, "
                + "hold_shortages = '[{\"productId\":\"" + product + "\",\"sku\":\"SKU-9\",\"requested\":2,"
                + "\"availableTotal\":1,\"reason\":\"INSUFFICIENT_STOCK\"}]'::jsonb");

        JsonNode detail = detail(order);

        assertThat(detail.get("holdReason").asString()).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(detail.get("heldAt").asString()).isNotBlank();
        assertThat(detail.get("reservationAttempts").asInt()).isEqualTo(2);
        JsonNode shortage = detail.get("holdShortages").get(0);
        assertThat(shortage.get("productId").asString()).isEqualTo(product.toString());
        assertThat(shortage.get("sku").asString()).isEqualTo("SKU-9");
        assertThat(shortage.get("requested").asInt()).isEqualTo(2);
        assertThat(shortage.get("availableTotal").asLong()).isEqualTo(1);
        assertThat(shortage.get("reason").asString()).isEqualTo("INSUFFICIENT_STOCK");
        assertNoWarehouseData(detail);
    }

    /** UC-FULFILLMENT-002 criteria 5 and 6 (BR-4, BR-9). */
    @Test
    void showsPhotosOncePackedAndTrackingOnceShipped() throws Exception {
        JsonNode order = newOrder("A");
        assertThat(detail(order).get("packingAttachmentIds").isEmpty()).isTrue();
        set(order, "status = 'PACKED', " + packed() + ", carrier = 'Post', tracking_number = 'T1'");
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        photo(order, second, 2);
        photo(order, first, 1);

        JsonNode packedOrder = detail(order);

        assertThat(packedOrder.get("packingAttachmentIds").valueStream().map(JsonNode::asString))
                .containsExactly(first.toString(), second.toString());
        assertThat(packedOrder.has("carrier")).isFalse();
        assertThat(packedOrder.has("trackingNumber")).isFalse();
        assertThat(packedOrder.toString()).doesNotContain("parcel", "weight", "lengthMm");
        assertNoWarehouseData(packedOrder);

        set(order, "status = 'SHIPPED', shipped_at = now(), shipped_by = '" + STAFF + "'");
        JsonNode shipped = detail(order);

        assertThat(shipped.get("carrier").asString()).isEqualTo("Post");
        assertThat(shipped.get("trackingNumber").asString()).isEqualTo("T1");
        for (String step : List.of("readyForPickingAt", "pickingStartedAt", "pickedAt", "packedAt", "shippedAt")) {
            assertThat(shipped.has(step)).as(step).isTrue();
        }
        assertNoWarehouseData(shipped);
    }

    private void photo(JsonNode order, UUID attachment, int position) {
        jdbc.sql("""
                INSERT INTO parcel_attachment (order_id, attachment_id, seller_id, position)
                VALUES (?::uuid, ?, ?, ?)
                """).params(id(order), attachment, sellerId, position).update();
    }

    /** UC-FULFILLMENT-002 criterion 7 (BR-5); the staff-only note is never shown (TL-33). */
    @Test
    void aCancelledOrderShowsTheRoleOnly() throws Exception {
        JsonNode order = newOrder("A");
        set(order, "status = 'CANCELLED', warehouse_id = '" + WAREHOUSE + "', cancelled_at = now(), cancelled_by = '"
                + STAFF + "', cancelled_by_role = 'WAREHOUSE_MANAGER', cancelled_from_status = 'PICKING', "
                + "cancellation_reason_code = 'ITEM_DAMAGED', cancellation_note = 'staff only remark'");

        JsonNode detail = detail(order);

        assertThat(detail.get("cancelledByRole").asString()).isEqualTo("WAREHOUSE_MANAGER");
        assertThat(detail.get("cancelledFromStatus").asString()).isEqualTo("PICKING");
        assertThat(detail.get("cancellationReasonCode").asString()).isEqualTo("ITEM_DAMAGED");
        assertThat(detail.get("cancelledAt").asString()).isNotBlank();
        assertThat(detail.toString()).doesNotContain("staff only remark");
        assertNoWarehouseData(detail);
    }

    private void assertNoWarehouseData(JsonNode detail) throws Exception {
        for (String text : List.of(detail.toString(), read(seller, "").body().toString())) {
            assertThat(text).doesNotContainIgnoringCase("warehouseId").doesNotContain(WAREHOUSE.toString(),
                    RESERVATION.toString(), STAFF.toString());
        }
    }

    /** UC-FULFILLMENT-002 criterion 3 (BR-1): the contract of the seller view has no warehouse or staff field. */
    @Test
    void theSellerSchemasHaveNoWarehouseFields() throws Exception {
        JsonNode api = json.readTree(mvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString());
        // only what the seller paths use: the staff view under /ops has these fields on purpose
        var schemas = new LinkedHashSet<String>();
        api.get("paths").properties().stream().filter(path -> path.getKey().startsWith("/api/v1/fulfillment-orders"))
                .forEach(path -> addSchemas(api, path.getValue(), schemas));
        assertThat(schemas).contains("FulfillmentOrderResponse", "OrderLine", "HoldShortage", "OrderRecipient")
                .doesNotContain("StaffFulfillmentOrderResponse", "PickAllocation");
        var fields = new ArrayList<String>();
        schemas.forEach(name -> fields.addAll(api.at("/components/schemas/" + name + "/properties").propertyNames()));

        assertThat(fields).contains("orderNumber", "packingAttachmentIds", "cancelledByRole");
        Pattern forbidden = Pattern.compile("(?i).*(warehouse|location|barcode|unit|picklist|allocation|reservationid"
                + "|pickingtask|userid|parcel).*|.*By");
        Set<String> allowed = Set.of("cancelledByRole");
        assertThat(fields).filteredOn(f -> !allowed.contains(f)).noneMatch(f -> forbidden.matcher(f).matches());
    }

    /** Every component schema the node refers to, directly or through another one. */
    private static void addSchemas(JsonNode api, JsonNode node, Set<String> found) {
        String ref = node.path("$ref").asString("");
        if (!ref.isEmpty()) {
            String name = ref.substring(ref.lastIndexOf('/') + 1);
            if (found.add(name)) {
                addSchemas(api, api.at("/components/schemas/" + name), found);
            }
        }
        node.forEach(child -> addSchemas(api, child, found));
    }

    /** UC-FULFILLMENT-002 criterion 11 (E2). */
    @ParameterizedTest
    @ValueSource(strings = {"?status=LOST", "?type=GIFT", "?createdFrom=yesterday", "?createdTo=%2B20000-01-01T00:00:00Z",
            "?size=101", "?size=0", "?page=-1", "?sort=orderNumber,asc", "?sort=createdAt,sideways", "?q=%00",
            "/not-a-uuid"})
    void refusesInvalidParameters(String query) throws Exception {
        Result result = read(seller, query);

        assertThat(result.status()).isEqualTo(400);
        assertThat(result.body().get("code").asString()).isEqualTo("VALIDATION_FAILED");
    }

    /** UC-FULFILLMENT-002 criterion 12 (E3). */
    @Test
    void onlySellersAndAdminsRead() throws Exception {
        for (String path : List.of("", "/" + UUID.randomUUID())) {
            assertThat(read(null, path).status()).isEqualTo(401);
            for (String role : List.of("WAREHOUSE_WORKER", "WAREHOUSE_MANAGER")) {
                Result result = read(token(userId, null, role), path);
                assertThat(result.status()).as(role).isEqualTo(403);
                assertThat(result.body().get("code").asString()).isEqualTo("ACCESS_DENIED");
            }
        }
    }
}
