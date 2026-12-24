package com.wfp.seller.provisioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import com.wfp.seller.provisioning.SellerAccessGranter.ProvisioningException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/** Answers of Keycloak that the correct realm export does not produce, from a stub. */
class KeycloakSellerAccessTest {

    private final List<String> calls = new ArrayList<>();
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
                "seller-provisioning", "secret", Duration.ofSeconds(5), Duration.ofSeconds(5), 1, 1,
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
}
