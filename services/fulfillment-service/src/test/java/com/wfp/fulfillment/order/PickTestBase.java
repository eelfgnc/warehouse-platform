package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * An order that is ready for picking with three mugs (tracked by quantity) from two locations and two serialized
 * phones from one location.
 */
abstract class PickTestBase extends TaskStartedTestBase {

    static final String PICKED = "fulfillment.FulfillmentOrderPicked.v1";
    static final String PICK_AUDIT = "ORDER_PICKED";

    final String worker = staff(workerId, "WAREHOUSE_WORKER", warehouseId);

    final UUID firstUnit = UUID.randomUUID();
    final UUID secondUnit = UUID.randomUUID();
    final String firstBarcode = "IU" + UUID.randomUUID().toString().substring(0, 8).toUpperCase() + "A";
    final String secondBarcode = "IU" + UUID.randomUUID().toString().substring(0, 8).toUpperCase() + "B";

    record Ready(UUID id, UUID mug, UUID phone, List<JsonNode> pickList) {

        /** The allocation of the mugs with this quantity, or of the phones. */
        JsonNode allocation(UUID product, int quantity) {
            return pickList.stream().filter(a -> a.get("productId").asString().equals(product.toString())
                    && a.get("quantity").asInt() == quantity).findFirst().orElseThrow();
        }
    }

    Ready readyToPick() throws Exception {
        UUID mug = product();
        UUID phone = serializedProduct();
        Result created = create(order(List.of(line(mug, 3), line(phone, 2))));
        assertThat(created.status()).isEqualTo(201);
        UUID orderId = UUID.fromString(created.body().get("id").asString());
        listener.onReservationEvent(envelope(UUID.randomUUID(), RESERVED, orderId, reserved(orderId, sellerId, List.of(
                allocation(mug, 1, List.of()), allocation(mug, 2, List.of()),
                allocation(phone, 2, List.of(unit(firstUnit, firstBarcode), unit(secondUnit, secondBarcode)))))));
        assertThat(status(orderId)).isEqualTo("READY_FOR_PICKING");
        var response = mvc.perform(get(OPS + "/" + orderId).header("Authorization", worker)).andReturn().getResponse();
        List<JsonNode> pickList = new ArrayList<>();
        json.readTree(response.getContentAsString()).get("pickList").forEach(pickList::add);
        return new Ready(orderId, mug, phone, pickList);
    }

    /** The confirmation that equals the pick list; tests change the maps. */
    Map<String, Object> confirmation(Ready order, long version) {
        List<Map<String, Object>> allocations = new ArrayList<>();
        allocations.add(entry(order.allocation(order.mug(), 1), 1));
        allocations.add(entry(order.allocation(order.mug(), 2), 2));
        allocations.add(entry(order.allocation(order.phone(), 2), 2, firstBarcode, secondBarcode));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", version);
        body.put("allocations", allocations);
        return body;
    }

    static Map<String, Object> entry(JsonNode allocation, int quantity, String... barcodes) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("allocationId", allocation.get("allocationId").asString());
        entry.put("quantity", quantity);
        entry.put("barcodes", new ArrayList<>(List.of(barcodes)));
        return entry;
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> entries(Map<String, Object> body) {
        return (List<Map<String, Object>>) body.get("allocations");
    }

    Result pick(String authorization, UUID orderId, String key, Object body) throws Exception {
        var request = post(OPS + "/" + orderId + "/pick").contentType("application/json")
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

    Result pick(UUID orderId, Object body) throws Exception {
        return pick(worker, orderId, UUID.randomUUID().toString(), body);
    }

    static void assertProblem(Result result, int status, String code) {
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.body().get("code").asString()).isEqualTo(code);
    }

    /** Nothing of a pick is stored. */
    void assertNotPicked(UUID orderId, String status, long version) {
        assertThat(row(orderId)).containsEntry("status", status).containsEntry("version", version);
        assertThat(row(orderId).get("picked_at")).isNull();
        assertThat(row(orderId).get("picked_by")).isNull();
        assertThat(published(orderId, PICKED)).isEmpty();
        assertThat(audited(orderId, PICK_AUDIT)).isEmpty();
    }
}
