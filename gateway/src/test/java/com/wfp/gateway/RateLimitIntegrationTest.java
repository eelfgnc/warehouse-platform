package com.wfp.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.gateway.support.GatewayClient;
import com.wfp.gateway.support.TestEnvironment;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"gateway.rate-limit.requests-per-minute=3", "management.server.port=0"})
class RateLimitIntegrationTest {

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestEnvironment.register(registry);
    }

    @Value("${local.server.port}")
    int port;

    @Test
    void exceedingTheLimitReturns429WithRetryAfterPerUser() {
        GatewayClient gateway = new GatewayClient(port);
        Map<String, String> user1 = Map.of("Authorization", "Bearer "
                + TestEnvironment.token("rate-user-1", "gateway", TestEnvironment.ISSUER, 300_000));
        Map<String, String> user2 = Map.of("Authorization", "Bearer "
                + TestEnvironment.token("rate-user-2", "gateway", TestEnvironment.ISSUER, 300_000));

        for (int i = 0; i < 3; i++) {
            assertThat(gateway.get("/api/v1/products", user1).statusCode()).isEqualTo(200);
        }
        HttpResponse<String> limited = gateway.get("/api/v1/products", user1);

        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.body()).contains("\"RATE_LIMITED\"");
        assertThat(Long.parseLong(limited.headers().firstValue("Retry-After").orElseThrow())).isBetween(1L, 60L);
        assertThat(limited.headers().firstValue("X-Correlation-Id")).isPresent();
        // the limit is per user
        assertThat(gateway.get("/api/v1/products", user2).statusCode()).isEqualTo(200);
    }
}
