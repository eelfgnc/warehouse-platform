package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The order of {@link PickTestBase} after picking and packing: PACKED, version 3. */
abstract class ShipTestBase extends PackTestBase {

    static final String SHIPPED = "fulfillment.FulfillmentOrderShipped.v1";
    static final String SHIP_AUDIT = "ORDER_SHIPPED";

    Ready packed() throws Exception {
        Ready order = picked();
        assertThat(pack(order.id(), parcel(List.of())).status()).isEqualTo(200);
        return order;
    }

    /** A valid request for a freshly packed order; tests change the map. */
    static Map<String, Object> shipment() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", 3);
        body.put("carrier", "DHL");
        body.put("trackingNumber", "TRK-123");
        return body;
    }

    Result ship(String authorization, UUID orderId, String key, Object body) throws Exception {
        var request = post(OPS + "/" + orderId + "/ship").contentType("application/json")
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

    Result ship(UUID orderId, Object body) throws Exception {
        return ship(worker, orderId, UUID.randomUUID().toString(), body);
    }

    /** Nothing of a shipment is stored. */
    void assertNotShipped(UUID orderId, String status, long version) {
        assertThat(row(orderId)).containsEntry("status", status).containsEntry("version", version);
        assertThat(row(orderId).get("shipped_at")).isNull();
        assertThat(row(orderId).get("carrier")).isNull();
        assertThat(row(orderId).get("tracking_number")).isNull();
        assertThat(published(orderId, SHIPPED)).isEmpty();
        assertThat(audited(orderId, SHIP_AUDIT)).isEmpty();
    }
}
