package com.wfp.inbound.common.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class RequestHasherTest {

    private final RequestHasher hasher = new RequestHasher(JsonMapper.builder().build());

    @Test
    void isIndependentOfKeyOrderAndWhitespace() {
        String a = hasher.hash("createInboundShipment", "/api/v1/inbound-shipments", "{\"name\":\"A\",\"dims\":{\"x\":1,\"y\":2},\"tags\":[1,2]}");
        String b = hasher.hash("createInboundShipment", "/api/v1/inbound-shipments", "{ \"tags\": [1, 2], \"dims\": {\"y\":2,\"x\":1}, \"name\": \"A\" }");

        assertThat(a).isEqualTo(b).hasSize(64).matches("[0-9a-f]+");
    }

    @Test
    void differsForOtherBodyOperationOrPath() {
        String base = hasher.hash("createInboundShipment", "/api/v1/inbound-shipments", "{\"name\":\"A\"}");

        assertThat(hasher.hash("createInboundShipment", "/api/v1/inbound-shipments", "{\"name\":\"B\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("submitInboundShipment", "/api/v1/inbound-shipments", "{\"name\":\"A\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("createInboundShipment", "/api/v1/other", "{\"name\":\"A\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("createInboundShipment", "/api/v1/inbound-shipments", "[1,2]")).isNotEqualTo(base);
    }

    @Test
    void acceptsRequestsWithoutBody() {
        assertThat(hasher.hash("cancelInboundShipment", "/api/v1/inbound-shipments/1/cancel", null))
                .isEqualTo(hasher.hash("cancelInboundShipment", "/api/v1/inbound-shipments/1/cancel", " "));
    }
}
