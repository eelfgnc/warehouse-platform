package com.wfp.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.gateway.support.GatewayClient;
import com.wfp.gateway.support.TestEnvironment;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "gateway.max-request-size=11KB",
        "spring.http.clients.read-timeout=1s",
        "management.server.port=0",
        // nothing listens on port 1: simulates an unreachable backend service
        "ACTIVITY_SERVICE_URL=http://localhost:1"
})
@ExtendWith(OutputCaptureExtension.class)
class GatewayIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestEnvironment.register(registry);
        // registered last so the unreachable activity-service wins over the stub
        registry.add("ACTIVITY_SERVICE_URL", () -> "http://localhost:1");
    }

    @Value("${local.server.port}")
    int port;

    @Value("${local.management.port}")
    int managementPort;

    private GatewayClient gateway() {
        return new GatewayClient(port);
    }

    private static Map<String, String> auth() {
        return Map.of("Authorization", "Bearer " + TestEnvironment.token());
    }

    static Stream<Arguments> routes() {
        return Stream.of(
                Arguments.of("/api/v1/seller-applications", "seller"),
                Arguments.of("/api/v1/sellers/123", "seller"),
                Arguments.of("/api/v1/products?page=0&size=5", "catalog"),
                Arguments.of("/api/v1/inbound-shipments/abc/packages", "inbound"),
                Arguments.of("/api/v1/ops/inbound-shipments", "inbound"),
                Arguments.of("/api/v1/warehouses", "warehouse"),
                Arguments.of("/api/v1/locations", "warehouse"),
                Arguments.of("/api/v1/staff-members", "warehouse"),
                Arguments.of("/api/v1/tasks", "warehouse"),
                Arguments.of("/api/v1/stock-summaries", "inventory"),
                Arguments.of("/api/v1/inventory-units", "inventory"),
                Arguments.of("/api/v1/quarantine-lots", "inventory"),
                Arguments.of("/api/v1/low-stock-thresholds", "inventory"),
                Arguments.of("/api/v1/stock-items", "inventory"),
                Arguments.of("/api/v1/stock-adjustments", "inventory"),
                Arguments.of("/api/v1/stock-moves", "inventory"),
                Arguments.of("/api/v1/ops/inventory-units", "inventory"),
                Arguments.of("/api/v1/ops/quarantine-lots", "inventory"),
                Arguments.of("/api/v1/fulfillment-orders", "fulfillment"),
                Arguments.of("/api/v1/ops/fulfillment-orders/1", "fulfillment"),
                Arguments.of("/api/v1/attachments/1", "attachment"));
    }

    @ParameterizedTest
    @MethodSource("routes")
    void routesByPathPrefixToTheConfiguredService(String path, String service) throws Exception {
        HttpResponse<String> response = gateway().get(path, auth());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(response.body()).get("service").asString()).isEqualTo(service);
        assertThat(TestEnvironment.RECEIVED.get(service).get(":path")).isEqualTo(path);
    }

    @Test
    void forwardsTokenAndPassesBackendErrorsThroughUnchanged() throws Exception {
        HttpResponse<String> response = gateway().get("/api/v1/products/conflict", auth());

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(response.headers().firstValue("X-Backend")).hasValue("catalog");
        assertThat(TestEnvironment.RECEIVED.get("catalog").get("authorization"))
                .isEqualTo(auth().get("Authorization"));
    }

    @Test
    void internalAndUnknownPathsAreNotRouted() throws Exception {
        for (String path : new String[] {"/internal/v1/anything", "/api/v1/unknown"}) {
            HttpResponse<String> response = gateway().get(path, auth());

            assertThat(response.statusCode()).as(path).isEqualTo(404);
            JsonNode problem = JSON.readTree(response.body());
            assertThat(problem.get("code").asString()).isEqualTo("RESOURCE_NOT_FOUND");
        }
    }

    @Test
    void missingTokenReturns401ProblemDetails() throws Exception {
        HttpResponse<String> response = gateway().get("/api/v1/products", Map.of());

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(response.headers().firstValue("WWW-Authenticate")).hasValue("Bearer");
        JsonNode problem = JSON.readTree(response.body());
        assertThat(problem.get("code").asString()).isEqualTo("UNAUTHENTICATED");
        assertThat(problem.get("status").asInt()).isEqualTo(401);
        assertThat(problem.get("type").asString()).isEqualTo("urn:wfp:problem:unauthenticated");
        assertThat(problem.get("instance").asString()).isEqualTo("/api/v1/products");
        assertThat(problem.get("correlationId").asString())
                .isEqualTo(response.headers().firstValue("X-Correlation-Id").orElseThrow());
    }

    @Test
    void invalidTokensReturn401AndNeverReachTheBackend() {
        TestEnvironment.RECEIVED.remove("seller");
        Map<String, String> garbage = Map.of("Authorization", "Bearer not-a-jwt");
        Map<String, String> expired = Map.of("Authorization",
                "Bearer " + TestEnvironment.token("u", "gateway", TestEnvironment.ISSUER, -120_000));
        Map<String, String> wrongAudience = Map.of("Authorization",
                "Bearer " + TestEnvironment.token("u", "other", TestEnvironment.ISSUER, 300_000));
        Map<String, String> wrongIssuer = Map.of("Authorization",
                "Bearer " + TestEnvironment.token("u", "gateway", "http://evil.example/realms/x", 300_000));

        for (Map<String, String> headers : new Map[] {garbage, expired, wrongAudience, wrongIssuer}) {
            HttpResponse<String> response = gateway().get("/api/v1/sellers", headers);
            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(response.body()).contains("\"UNAUTHENTICATED\"");
        }
        assertThat(TestEnvironment.RECEIVED).doesNotContainKey("seller");
    }

    @Test
    void generatesCorrelationIdAndForwardsItDownstream() {
        HttpResponse<String> response = gateway().get("/api/v1/products", auth());

        String correlationId = response.headers().firstValue("X-Correlation-Id").orElseThrow();
        assertThat(correlationId).matches("[0-9a-f]{32}");
        Map<String, String> received = TestEnvironment.RECEIVED.get("catalog");
        assertThat(received.get("x-correlation-id")).isEqualTo(correlationId);
        assertThat(received.get("traceparent")).matches("00-" + correlationId + "-[0-9a-f]{16}-0[01]");
    }

    @Test
    void accessLogLineIsJsonWithTheTraceIdAndSpanIdSentToTheService(CapturedOutput output) throws Exception {
        String traceId = gateway().get("/api/v1/products", auth()).headers()
                .firstValue("X-Correlation-Id").orElseThrow();

        // written just after the response is sent, so it can arrive slightly later than the response
        String line = null;
        for (int i = 0; line == null && i < 50; i++) {
            Thread.sleep(100);
            line = output.getOut().lines()
                    .filter(l -> l.contains("gateway.access") && l.contains(traceId)).findFirst().orElse(null);
        }
        assertThat(line).as("access log line of trace " + traceId).isNotNull();
        JsonNode json = JSON.readTree(line);
        assertThat(json.path("traceId").asString()).isEqualTo(traceId);
        assertThat(json.path("spanId").asString()).matches("[0-9a-f]{16}");
        assertThat(TestEnvironment.RECEIVED.get("catalog").get("traceparent"))
                .startsWith("00-" + traceId + "-" + json.path("spanId").asString() + "-");
    }

    @Test
    void ignoresClientSuppliedTraceAndIdentityHeaders() {
        String clientTrace = "4bf92f3577b34da6a3ce929d0e0e4736";
        HttpResponse<String> response = gateway().get("/api/v1/products", Map.of(
                "Authorization", auth().get("Authorization"),
                "traceparent", "00-" + clientTrace + "-00f067aa0ba902b7-01",
                "X-Correlation-Id", "forged",
                "X-User-Id", "u", "X-Seller-Id", "s", "X-Warehouse-Id", "w"));

        String correlationId = response.headers().firstValue("X-Correlation-Id").orElseThrow();
        assertThat(correlationId).matches("[0-9a-f]{32}").isNotEqualTo(clientTrace);
        Map<String, String> received = TestEnvironment.RECEIVED.get("catalog");
        assertThat(received.get("x-correlation-id")).isEqualTo(correlationId);
        assertThat(received.get("traceparent")).startsWith("00-" + correlationId + "-")
                .doesNotContain("00f067aa0ba902b7");
        // sampling is decided by the gateway (probability 0.0), not by the client's sampled flag
        assertThat(received.get("traceparent")).endsWith("-00");
        assertThat(received).doesNotContainKeys("x-user-id", "x-seller-id", "x-warehouse-id");
    }

    @Test
    void responseHasExactlyOneCorrelationIdHeaderEvenIfTheServiceSetsItsOwn() {
        HttpResponse<String> response = gateway().get("/api/v1/products", auth());

        assertThat(response.headers().allValues("X-Correlation-Id")).hasSize(1)
                .doesNotContain("from-catalog");
        assertThat(response.headers().firstValue("X-Backend")).hasValue("catalog");
    }

    @Test
    void slowBackendHitsTheReadTimeoutAndReturns503() throws Exception {
        HttpResponse<String> response = gateway().get("/api/v1/tasks/slow", auth());

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(response.headers().firstValue("Retry-After")).isPresent();
    }

    @Test
    void unreachableBackendReturns503ProblemDetails() throws Exception {
        HttpResponse<String> response = gateway().get("/api/v1/notifications", auth());

        assertThat(response.statusCode()).isEqualTo(503);
        JsonNode problem = JSON.readTree(response.body());
        assertThat(problem.get("code").asString()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(problem.get("correlationId").asString())
                .isEqualTo(response.headers().firstValue("X-Correlation-Id").orElseThrow());
    }

    @Test
    void oversizedRequestBodyIsRejectedWith413() throws Exception {
        HttpResponse<String> response = gateway().send("POST", "/api/v1/attachments", auth(), "x".repeat(12 * 1024));

        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo("FILE_TOO_LARGE");
    }

    @Test
    void bodyJustUnderTheLimitIsAcceptedIncludingMultipartOverhead() {
        // the limit is above 10 "MiB" on purpose: payload plus multipart boundary and part headers must pass
        String body = "--b\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.pdf\"\r\n\r\n"
                + "x".repeat(10 * 1024) + "\r\n--b--\r\n";
        HttpResponse<String> response = gateway().send("POST", "/api/v1/attachments",
                Map.of("Authorization", auth().get("Authorization"), "Content-Type", "multipart/form-data; boundary=b"),
                body);

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    void chunkedBodyAboveTheLimitIsRejectedWith413() throws Exception {
        java.io.InputStream endless = new java.io.ByteArrayInputStream(new byte[20 * 1024]);
        HttpResponse<String> response = gateway().send("POST", "/api/v1/attachments", auth(),
                java.net.http.HttpRequest.BodyPublishers.ofInputStream(() -> endless));

        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo("FILE_TOO_LARGE");
    }

    @Test
    void corsPreflightIsAnsweredForTheConfiguredOriginOnly() {
        Map<String, String> allowed = Map.of("Origin", "http://localhost:5173",
                "Access-Control-Request-Method", "POST",
                "Access-Control-Request-Headers", "authorization,idempotency-key");
        HttpResponse<String> ok = gateway().send("OPTIONS", "/api/v1/products", allowed, (String) null);

        assertThat(ok.statusCode()).isEqualTo(200);
        assertThat(ok.headers().firstValue("Access-Control-Allow-Origin")).hasValue("http://localhost:5173");
        assertThat(ok.headers().firstValue("Access-Control-Allow-Methods").orElse("")).contains("POST");

        HttpResponse<String> denied = gateway().send("OPTIONS", "/api/v1/products", Map.of(
                "Origin", "http://evil.example", "Access-Control-Request-Method", "POST"), (String) null);
        assertThat(denied.statusCode()).isEqualTo(403);
    }

    @Test
    void corsHeadersAreAddedToProxiedResponsesAndExposeCorrelationId() {
        HttpResponse<String> response = gateway().get("/api/v1/products", Map.of(
                "Authorization", auth().get("Authorization"), "Origin", "http://localhost:5173"));

        assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).hasValue("http://localhost:5173");
        assertThat(response.headers().firstValue("Access-Control-Expose-Headers").orElse(""))
                .contains("X-Correlation-Id");
    }

    @Test
    void actuatorIsOnlyOnTheManagementPort() {
        GatewayClient management = new GatewayClient(managementPort);

        assertThat(management.get("/actuator/health", Map.of()).statusCode()).isEqualTo(200);
        assertThat(management.get("/actuator/prometheus", Map.of()).statusCode()).isEqualTo(200);
        assertThat(gateway().get("/actuator/prometheus", Map.of()).statusCode()).isIn(401, 404);
    }
}
