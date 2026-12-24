package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.wfp.fulfillment.support.InventoryStub;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Orders made through the API and the reservation results of inventory-service. The payloads have the shape of PR
 * #281 and architecture/services/events.md.
 */
abstract class ReservationTestBase extends OrderTestBase {

    static final String RESERVED = "inventory.InventoryReserved.v1";
    static final String FAILED = "inventory.InventoryReservationFailed.v1";
    static final String READY = "fulfillment.FulfillmentOrderReadyForPicking.v1";
    static final String PUT_ON_HOLD = "fulfillment.FulfillmentOrderPutOnHold.v1";
    static final String RETRIED = "fulfillment.FulfillmentOrderReservationRetried.v1";
    static final String FAILED_AT = "2026-12-24T10:00:05.000Z";
    static final String RESERVED_AT = "2026-12-24T10:00:07.000Z";

    record Placed(UUID id, UUID productId, int quantity) {
    }

    @Autowired ReservationListener listener;

    final UUID warehouseId = UUID.randomUUID();

    Placed placed(int quantity) throws Exception {
        UUID product = product();
        Result created = create(order(List.of(line(product, quantity))));
        assertThat(created.status()).isEqualTo(201);
        return new Placed(UUID.fromString(created.body().get("id").asString()), product, quantity);
    }

    /** An order whose reservation failed, applied without Kafka. */
    Placed onHold() throws Exception {
        Placed order = placed(2);
        listener.onReservationEvent(envelope(UUID.randomUUID(), FAILED, order.id(), failed(order)));
        return order;
    }

    UUID serializedProduct() {
        UUID id = product();
        jdbc.sql("UPDATE product_summary SET tracking_mode = 'SERIALIZED' WHERE product_id = ?").param(id).update();
        return id;
    }

    static Map<String, Object> unit(UUID unitId, String barcode) {
        return Map.of("unitId", unitId, "barcode", barcode);
    }

    static Map<String, Object> allocation(UUID productId, int quantity, List<Map<String, Object>> units) {
        return Map.of("productId", productId, "sku", "SKU-A", "locationId", UUID.randomUUID(),
                "locationCode", "A-01-02", "quantity", quantity, "units", new ArrayList<>(units));
    }

    String reserved(UUID orderId, UUID seller, List<Map<String, Object>> allocations) {
        return json.writeValueAsString(Map.of("reservationId", UUID.randomUUID(), "fulfillmentOrderId", orderId,
                "sellerId", seller, "warehouseId", warehouseId, "allocations", allocations,
                "reservedAt", RESERVED_AT));
    }

    String reserved(Placed order) {
        return reserved(order.id(), sellerId,
                List.of(allocation(order.productId(), order.quantity(), List.of())));
    }

    String failed(UUID orderId, UUID seller, String reason, List<Map<String, Object>> shortages) {
        return json.writeValueAsString(Map.of("fulfillmentOrderId", orderId, "sellerId", seller, "reason", reason,
                "shortages", shortages, "failedAt", FAILED_AT));
    }

    static Map<String, Object> shortage(UUID productId, int requested, int availableTotal, String reason) {
        return Map.of("productId", productId, "requested", requested, "availableTotal", availableTotal,
                "reason", reason);
    }

    String failed(Placed order) {
        return failed(order.id(), sellerId, "INSUFFICIENT_STOCK",
                List.of(shortage(order.productId(), order.quantity(), 0, "INSUFFICIENT_STOCK")));
    }

    static String envelope(UUID eventId, String type, UUID orderId, String data) {
        return """
                {"specversion":"1.0","id":"%s","source":"/inventory-service","type":"%s","subject":"%s",
                 "time":"2026-12-24T10:00:00.000Z","datacontenttype":"application/json","data":%s}
                """.formatted(eventId, type, orderId, data);
    }

    Map<String, Object> row(UUID orderId) {
        return jdbc.sql("SELECT * FROM fulfillment_order WHERE id = ?").param(orderId).query().singleRow();
    }

    String status(UUID orderId) {
        return (String) row(orderId).get("status");
    }

    /** The envelopes in the outbox for an order, of one type. */
    List<tools.jackson.databind.JsonNode> published(UUID orderId, String type) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE message_key = ? AND event_type = ? ORDER BY seq")
                .params(orderId.toString(), type).query(String.class).list().stream().map(json::readTree).toList();
    }

    /** The audit entries of an order with the action. */
    List<tools.jackson.databind.JsonNode> audited(UUID orderId, String action) {
        return published(orderId, "audit.AuditRecorded.v1").stream().map(event -> event.get("data"))
                .filter(data -> data.get("action").asString().equals(action)).toList();
    }

    long processed(UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM processed_event WHERE event_id = ?").param(eventId)
                .query(Long.class).single();
    }

    long allocations(UUID orderId) {
        return jdbc.sql("SELECT count(*) FROM pick_allocation WHERE order_id = ?").param(orderId)
                .query(Long.class).single();
    }

    Result retry(String authorization, UUID orderId, String body, String key) throws Exception {
        var request = post(ORDERS + "/" + orderId + "/retry-reservation").contentType("application/json")
                .content(body);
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

    Result retry(String authorization, UUID orderId, long version) throws Exception {
        return retry(authorization, orderId, "{\"version\":" + version + "}", null);
    }

    long version(UUID orderId) {
        return (long) row(orderId).get("version");
    }

    static void shortInventory(UUID productId) {
        InventoryStub.answer(200, """
                {"fulfillable":false,"shortages":[{"productId":"%s","requested":2,"availableTotal":1,
                 "reason":"INSUFFICIENT_STOCK"}]}""".formatted(productId));
    }
}
