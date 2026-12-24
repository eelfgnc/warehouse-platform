package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.fulfillment.support.TestTokens;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Orders that are ready for picking, and the event with which warehouse-service starts their task. */
abstract class TaskStartedTestBase extends ReservationTestBase {

    static final String OPS = "/api/v1/ops/fulfillment-orders";
    static final String STARTED_AT = "2026-12-24T11:00:00.000Z";

    final UUID workerId = UUID.randomUUID();

    Placed ready() throws Exception {
        Placed order = placed(2);
        listener.onReservationEvent(envelope(UUID.randomUUID(), RESERVED, order.id(), reserved(order)));
        assertThat(status(order.id())).isEqualTo("READY_FOR_PICKING");
        return order;
    }

    /** The data of a started picking task of the order; tests change the map. */
    Map<String, Object> task(UUID orderId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("taskId", UUID.randomUUID());
        data.put("taskType", "PICKING");
        data.put("warehouseId", warehouseId);
        data.put("sellerId", sellerId);
        data.put("sourceType", "FULFILLMENT_ORDER");
        data.put("sourceId", orderId);
        data.put("sourceNumber", "FO-00000001");
        data.put("status", "IN_PROGRESS");
        data.put("startedByUserId", workerId);
        data.put("startedAt", STARTED_AT);
        return data;
    }

    String taskEvent(UUID eventId, Object data) {
        Object taskId = data instanceof Map<?, ?> map ? map.get("taskId") : UUID.randomUUID();
        return """
                {"specversion":"1.0","id":"%s","source":"/warehouse-service","type":"%s","subject":"%s",
                 "time":"2026-12-24T11:00:00.000Z","datacontenttype":"application/json","sellerid":"%s","data":%s}
                """.formatted(eventId, TaskListener.STARTED, taskId, sellerId, json.writeValueAsString(data));
    }

    static String staff(UUID user, String role, UUID... warehouses) {
        return "Bearer " + TestTokens.token(user.toString(), List.of(role), null,
                java.util.Arrays.stream(warehouses).map(UUID::toString).toList());
    }
}
