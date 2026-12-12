package com.wfp.catalog.common.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class RequestHasherTest {

    private final RequestHasher hasher = new RequestHasher(JsonMapper.builder().build());

    @Test
    void isIndependentOfKeyOrderAndWhitespace() {
        String a = hasher.hash("createProduct", "/api/v1/products", "{\"sku\":\"A\",\"dims\":{\"x\":1,\"y\":2},\"tags\":[1,2]}");
        String b = hasher.hash("createProduct", "/api/v1/products", "{ \"tags\": [1, 2], \"dims\": {\"y\":2,\"x\":1}, \"sku\": \"A\" }");

        assertThat(a).isEqualTo(b).hasSize(64).matches("[0-9a-f]+");
    }

    @Test
    void differsForOtherBodyOperationOrPath() {
        String base = hasher.hash("createProduct", "/api/v1/products", "{\"sku\":\"A\"}");

        assertThat(hasher.hash("createProduct", "/api/v1/products", "{\"sku\":\"B\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("updateProduct", "/api/v1/products", "{\"sku\":\"A\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("createProduct", "/api/v1/other", "{\"sku\":\"A\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("createProduct", "/api/v1/products", "[1,2]")).isNotEqualTo(base);
    }

    @Test
    void acceptsRequestsWithoutBody() {
        assertThat(hasher.hash("deactivateProduct", "/api/v1/products/1/deactivate", null))
                .isEqualTo(hasher.hash("deactivateProduct", "/api/v1/products/1/deactivate", " "));
    }
}
