package com.wfp.inventory.common.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class RequestHasherTest {

    private final RequestHasher hasher = new RequestHasher(JsonMapper.builder().build());

    @Test
    void isIndependentOfKeyOrderAndWhitespace() {
        String a = hasher.hash("createStockAdjustment", "/api/v1/stock-adjustments", "{\"reason\":\"A\",\"dims\":{\"x\":1,\"y\":2},\"tags\":[1,2]}");
        String b = hasher.hash("createStockAdjustment", "/api/v1/stock-adjustments", "{ \"tags\": [1, 2], \"dims\": {\"y\":2,\"x\":1}, \"reason\": \"A\" }");

        assertThat(a).isEqualTo(b).hasSize(64).matches("[0-9a-f]+");
    }

    @Test
    void differsForOtherBodyOperationOrPath() {
        String base = hasher.hash("createStockAdjustment", "/api/v1/stock-adjustments", "{\"reason\":\"A\"}");

        assertThat(hasher.hash("createStockAdjustment", "/api/v1/stock-adjustments", "{\"reason\":\"B\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("createStockMove", "/api/v1/stock-adjustments", "{\"reason\":\"A\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("createStockAdjustment", "/api/v1/other", "{\"reason\":\"A\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("createStockAdjustment", "/api/v1/stock-adjustments", "[1,2]")).isNotEqualTo(base);
    }

    @Test
    void acceptsRequestsWithoutBody() {
        assertThat(hasher.hash("decideQuarantineLot", "/api/v1/quarantine-lots/1/decide", null))
                .isEqualTo(hasher.hash("decideQuarantineLot", "/api/v1/quarantine-lots/1/decide", " "));
    }
}
