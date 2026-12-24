package com.wfp.seller.provisioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.sun.net.httpserver.HttpServer;
import com.wfp.seller.provisioning.SellerAccessGranter.ProvisioningException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.web.client.RestClient;

/** The token request, and answers of Keycloak that the correct realm export does not produce, from a stub. */
class KeycloakSellerAccessTest {

    private static final String SECRET = "top-secret-value";

    private final List<String> calls = new ArrayList<>();
    private final List<String> tokenCredentials = new ArrayList<>();
    private HttpServer keycloak;

    @AfterEach
    void stop() {
        keycloak.stop(0);
    }

    /** A realm that knows the user but lets the client map no role to it. */
    private KeycloakSellerAccess keycloakOfferingNoRole() throws IOException {
        keycloak = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        keycloak.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            calls.add(exchange.getRequestMethod() + " " + path.substring(path.lastIndexOf('/') + 1));
            if (path.endsWith("/token")) {
                tokenCredentials.add(exchange.getRequestHeaders().getFirst("Authorization"));
            }
            exchange.getRequestBody().readAllBytes();
            String answer = path.endsWith("/token") ? "{\"access_token\":\"t\"}"
                    : path.contains("/role-mappings/") ? "[]" : "{\"username\":\"jane\"}";
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        keycloak.start();
        String url = "http://" + keycloak.getAddress().getHostString() + ":" + keycloak.getAddress().getPort();
        return new KeycloakSellerAccess(RestClient.builder(), new ProvisioningProperties(url, "warehouse",
                "seller-provisioning", SECRET, Duration.ofSeconds(5), Duration.ofSeconds(5), 1, 1,
                Duration.ofSeconds(1), Duration.ofSeconds(1)));
    }

    @Test
    void aRoleThatIsNeitherOfferedNorMappedFailsTheGrant() throws IOException {
        KeycloakSellerAccess access = keycloakOfferingNoRole();
        UUID user = UUID.randomUUID();

        assertThatThrownBy(() -> access.grant(user, UUID.randomUUID()))
                .isInstanceOf(ProvisioningException.class)
                .hasMessage("Keycloak does not offer the role (read the role)");
        assertThat(calls).containsExactly("POST token", "GET " + user, "PUT " + user, "GET available", "GET realm");
    }

    /** The HTTP client writes request bodies to its debug log, so the secret must not be in one. */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void theClientSecretStaysOutOfTheDebugLog(CapturedOutput output) throws IOException {
        KeycloakSellerAccess access = keycloakOfferingNoRole();
        String basic = Base64.getEncoder()
                .encodeToString(("seller-provisioning:" + SECRET).getBytes(StandardCharsets.UTF_8));
        Logger spring = (Logger) LoggerFactory.getLogger("org.springframework");
        Level before = spring.getLevel();
        spring.setLevel(Level.TRACE);
        try {
            assertThatThrownBy(() -> access.grant(UUID.randomUUID(), UUID.randomUUID()))
                    .isInstanceOf(ProvisioningException.class);
        } finally {
            spring.setLevel(before);
        }

        assertThat(output.getAll()).as("the request bodies are logged").contains("client_credentials")
                .doesNotContain(SECRET).doesNotContain(basic);
        assertThat(tokenCredentials).containsExactly("Basic " + basic);
    }
}
