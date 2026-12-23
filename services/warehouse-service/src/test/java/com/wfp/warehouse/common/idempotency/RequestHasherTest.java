package com.wfp.warehouse.common.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class RequestHasherTest {

    private final RequestHasher hasher = new RequestHasher(JsonMapper.builder().build());

    @Test
    void isIndependentOfKeyOrderAndWhitespace() {
        String a = hasher.hash("createWarehouse", "/api/v1/warehouses", "{\"name\":\"A\",\"dims\":{\"x\":1,\"y\":2},\"tags\":[1,2]}");
        String b = hasher.hash("createWarehouse", "/api/v1/warehouses", "{ \"tags\": [1, 2], \"dims\": {\"y\":2,\"x\":1}, \"name\": \"A\" }");

        assertThat(a).isEqualTo(b).hasSize(64).matches("[0-9a-f]+");
    }

    @Test
    void differsForOtherBodyOperationOrPath() {
        String base = hasher.hash("createWarehouse", "/api/v1/warehouses", "{\"name\":\"A\"}");

        assertThat(hasher.hash("createWarehouse", "/api/v1/warehouses", "{\"name\":\"B\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("createLocation", "/api/v1/warehouses", "{\"name\":\"A\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("createWarehouse", "/api/v1/other", "{\"name\":\"A\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("createWarehouse", "/api/v1/warehouses", "[1,2]")).isNotEqualTo(base);
    }

    @Test
    void acceptsRequestsWithoutBody() {
        assertThat(hasher.hash("deactivateWarehouse", "/api/v1/warehouses/1/deactivate", null))
                .isEqualTo(hasher.hash("deactivateWarehouse", "/api/v1/warehouses/1/deactivate", " "));
    }
}
