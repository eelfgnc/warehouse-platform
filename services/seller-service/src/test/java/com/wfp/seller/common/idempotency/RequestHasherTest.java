package com.wfp.seller.common.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class RequestHasherTest {

    private final RequestHasher hasher = new RequestHasher(JsonMapper.builder().build());

    @Test
    void isIndependentOfKeyOrderAndWhitespace() {
        String a = hasher.hash("submitSellerApplication", "/api/v1/seller-applications", "{\"companyName\":\"A\",\"dims\":{\"x\":1,\"y\":2},\"tags\":[1,2]}");
        String b = hasher.hash("submitSellerApplication", "/api/v1/seller-applications", "{ \"tags\": [1, 2], \"dims\": {\"y\":2,\"x\":1}, \"companyName\": \"A\" }");

        assertThat(a).isEqualTo(b).hasSize(64).matches("[0-9a-f]+");
    }

    @Test
    void differsForOtherBodyOperationOrPath() {
        String base = hasher.hash("submitSellerApplication", "/api/v1/seller-applications", "{\"companyName\":\"A\"}");

        assertThat(hasher.hash("submitSellerApplication", "/api/v1/seller-applications", "{\"companyName\":\"B\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("updateOwnSellerProfile", "/api/v1/seller-applications", "{\"companyName\":\"A\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("submitSellerApplication", "/api/v1/other", "{\"companyName\":\"A\"}")).isNotEqualTo(base);
        assertThat(hasher.hash("submitSellerApplication", "/api/v1/seller-applications", "[1,2]")).isNotEqualTo(base);
    }

    @Test
    void acceptsRequestsWithoutBody() {
        assertThat(hasher.hash("rejectSellerApplication", "/api/v1/seller-applications/1/reject", null))
                .isEqualTo(hasher.hash("rejectSellerApplication", "/api/v1/seller-applications/1/reject", " "));
    }
}
