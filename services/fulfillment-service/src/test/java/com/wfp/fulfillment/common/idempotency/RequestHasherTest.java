package com.wfp.fulfillment.common.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class RequestHasherTest {

    private final RequestHasher hasher = new RequestHasher(JsonMapper.builder().build());

    @Test
    void isIndependentOfKeyOrderAndWhitespace() {
        String a = hasher.hash("createFulfillmentOrder", "/api/v1/fulfillment-orders", "{\"reason\":\"A\",\"dims\":{\"x\":1,\"y\":2},\"tags\":[1,2]}");
        String b = hasher.hash("createFulfillmentOrder", "/api/v1/fulfillment-orders", "{ \"tags\": [1, 2], \"dims\": {\"y\":2,\"x\":1}, \"reason\": \"A\" }");

        assertThat(a).isEqualTo(b).hasSize(64).matches("[0-9a-f]+");
    }

    @Test
    void differsForOtherBodyOperationOrPath() {
        String base = hasher.hash("createFulfillmentOrder", "/api/v1/fulfillment-orders", "{\"reason\":\"A\"}");

        assertThat(hasher.hash("createFulfillmentOrder", "/api/v1/fulfillment-orders", "{\"reason\":\"B\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("shipFulfillmentOrder", "/api/v1/fulfillment-orders", "{\"reason\":\"A\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("createFulfillmentOrder", "/api/v1/other", "{\"reason\":\"A\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("createFulfillmentOrder", "/api/v1/fulfillment-orders", "[1,2]")).isNotEqualTo(base);
    }

    @Test
    void acceptsRequestsWithoutBody() {
        assertThat(hasher.hash("decideQuarantineLot", "/api/v1/quarantine-lots/1/decide", null))
                .isEqualTo(hasher.hash("decideQuarantineLot", "/api/v1/quarantine-lots/1/decide", " "));
    }
}
