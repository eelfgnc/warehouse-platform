package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.wfp.fulfillment.support.AttachmentStub;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;

/** The order of {@link PickTestBase} after its pick: PICKED, version 2, with two serialized units. */
abstract class PackTestBase extends PickTestBase {

    static final String PACKED = "fulfillment.FulfillmentOrderPacked.v1";
    static final String PACK_AUDIT = "ORDER_PACKED";

    @BeforeEach
    void resetAttachments() {
        AttachmentStub.reset();
    }

    Ready picked() throws Exception {
        Ready order = readyToPick();
        assertThat(pick(order.id(), confirmation(order, 1)).status()).isEqualTo(200);
        return order;
    }

    static List<UUID> photos(int count) {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ids.add(UUID.randomUUID());
        }
        return ids;
    }

    /** A valid request for a freshly picked order; tests change the map. */
    static Map<String, Object> parcel(List<UUID> attachmentIds) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", 2);
        body.put("weightGrams", 1250);
        body.put("lengthMm", 300);
        body.put("widthMm", 200);
        body.put("heightMm", 100);
        body.put("attachmentIds", attachmentIds);
        return body;
    }

    Result pack(String authorization, UUID orderId, String key, Object body) throws Exception {
        var request = post(OPS + "/" + orderId + "/pack").contentType("application/json")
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

    Result pack(UUID orderId, Object body) throws Exception {
        return pack(worker, orderId, null, body);
    }

    List<UUID> storedPhotos(UUID orderId) {
        return jdbc.sql("SELECT attachment_id FROM parcel_attachment WHERE order_id = ? ORDER BY position")
                .param(orderId).query(UUID.class).list();
    }

    /** Nothing of a packing is stored. */
    void assertNotPacked(UUID orderId) {
        assertThat(row(orderId)).containsEntry("status", "PICKED").containsEntry("version", 2L);
        assertThat(row(orderId).get("packed_at")).isNull();
        assertThat(row(orderId).get("parcel_weight_grams")).isNull();
        assertThat(storedPhotos(orderId)).isEmpty();
        assertThat(published(orderId, PACKED)).isEmpty();
        assertThat(audited(orderId, PACK_AUDIT)).isEmpty();
    }
}
