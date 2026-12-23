package com.wfp.seller.provisioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.seller.provisioning.SellerAccessGranter.ProvisioningException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;

/** UC-SELLER-006 against a real Keycloak with the realm export of {@code infra/}. */
class KeycloakProvisioningIntegrationTest extends ProvisioningTestBase {

    private static final String REALM_FILE = "../../infra/keycloak/warehouse-realm.json";
    private static final String TEST_SECRET = "test-only";
    private static final GenericContainer<?> KEYCLOAK = keycloak();

    @Autowired SellerAccessGranter granter;
    @Autowired ProvisioningProperties properties;

    private static GenericContainer<?> keycloak() {
        var container = new GenericContainer<>("quay.io/keycloak/keycloak:26.4.0")
                .withCommand("start-dev", "--import-realm")
                .withCopyFileToContainer(MountableFile.forHostPath(REALM_FILE),
                        "/opt/keycloak/data/import/warehouse-realm.json")
                .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin").withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", TEST_SECRET)
                // a shorter start: no optimizing compiler for the few requests of this test
                .withEnv("JAVA_OPTS_APPEND", "-XX:TieredStopAtLevel=1")
                .withExposedPorts(8080)
                .waitingFor(Wait.forHttp("/realms/warehouse").forPort(8080).withStartupTimeout(Duration.ofMinutes(5)));
        // every client secret of the realm export is a placeholder
        try {
            var secrets = Pattern.compile("\\$\\{(\\w+_SECRET)}")
                    .matcher(java.nio.file.Files.readString(java.nio.file.Path.of(REALM_FILE)));
            while (secrets.find()) {
                container.withEnv(secrets.group(1), TEST_SECRET);
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return container;
    }

    @DynamicPropertySource
    static void keycloakProperties(DynamicPropertyRegistry registry) {
        KEYCLOAK.start();
        registry.add("seller.provisioning.keycloak-url", KeycloakProvisioningIntegrationTest::url);
        registry.add("seller.provisioning.client-secret", () -> TEST_SECRET);
    }

    @AfterAll
    static void stopKeycloak() {
        KEYCLOAK.stop();
    }

    private static String url() {
        return "http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080);
    }

    private final RestClient http = RestClient.create();

    private String login(String realm, String client, String username, String password) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "password");
        form.add("client_id", client);
        form.add("username", username);
        form.add("password", password);
        return json.readTree(http.post().uri(url() + "/realms/" + realm + "/protocol/openid-connect/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(String.class))
                .path("access_token").asString();
    }

    private String asAdmin() {
        return "Bearer " + login("master", "admin-cli", "admin", TEST_SECRET);
    }

    private String usersUrl() {
        return url() + "/admin/realms/warehouse/users";
    }

    /** A registered applicant without roles, with an attribute that provisioning must keep. */
    private UUID register(String email) {
        var location = http.post().uri(usersUrl()).header(HttpHeaders.AUTHORIZATION, asAdmin())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("username", email, "email", email, "firstName", "Jane", "lastName", "Doe", "enabled", true,
                        "emailVerified", true, "attributes", Map.of("note", List.of("keep me")),
                        "credentials", List.of(Map.of("type", "password", "value", "pw", "temporary", false))))
                .retrieve().toBodilessEntity().getHeaders().getLocation();
        String path = location.getPath();
        return UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
    }

    private JsonNode user(UUID id) {
        return json.readTree(http.get().uri(usersUrl() + "/" + id).header(HttpHeaders.AUTHORIZATION, asAdmin())
                .retrieve().body(String.class));
    }

    /** The claims of a fresh access token of the user. */
    private JsonNode claims(String email) {
        String payload = login("warehouse", "dev-cli", email, "pw").split("\\.")[1];
        return json.readTree(new String(Base64.getUrlDecoder().decode(payload), StandardCharsets.UTF_8));
    }

    private static List<String> roles(JsonNode claims) {
        List<String> roles = new ArrayList<>();
        claims.path("roles").forEach(role -> roles.add(role.asString()));
        return roles;
    }

    @Test
    void ac1_ac2_theNextTokenCarriesTheRoleAndTheSellerId_otherUsersAreUntouched_retryRepairs() throws Exception {
        String email = "a-" + UUID.randomUUID() + "@example.test";
        String otherEmail = "b-" + UUID.randomUUID() + "@example.test";
        UUID user = register(email);
        UUID other = register(otherEmail);
        JsonNode before = user(user);
        JsonNode otherBefore = user(other);
        assertThat(roles(claims(email))).doesNotContain("SELLER");

        UUID id = approvedSeller(user);
        assertThat(worker.processDue()).isEqualTo(1);

        assertThat(jobs(id).getFirst()).containsEntry("last_error", null).containsEntry("status", "SUCCEEDED");
        JsonNode claims = claims(email);
        assertThat(roles(claims)).contains("SELLER").doesNotContain("ADMIN", "WAREHOUSE_MANAGER", "SERVICE");
        assertThat(claims.path("seller_id").asString()).isEqualTo(id.toString());
        JsonNode after = user(user);
        assertThat(after.path("attributes").path("note").toString()).isEqualTo("[\"keep me\"]");
        for (String field : List.of("username", "email", "firstName", "lastName", "enabled", "emailVerified")) {
            assertThat(after.path(field)).as(field).isEqualTo(before.path(field));
        }
        assertThat(user(other)).isEqualTo(otherBefore);
        assertThat(roles(claims(otherEmail))).doesNotContain("SELLER");

        // alt1: somebody removes the seller ID in the console, the Admin's retry repairs it
        http.put().uri(usersUrl() + "/" + user).header(HttpHeaders.AUTHORIZATION, asAdmin())
                .contentType(MediaType.APPLICATION_JSON).body(json.writeValueAsString(before)).retrieve().toBodilessEntity();
        assertThat(claims(email).has("seller_id")).isFalse();
        retry(adminToken, id);
        assertThat(worker.processDue()).isEqualTo(1);
        assertThat(claims(email).path("seller_id").asString()).isEqualTo(id.toString());
    }

    @Test
    void e1_anUnknownUserIsRecordedWithAShortReason() throws Exception {
        UUID id = approvedSeller(UUID.randomUUID());
        worker.processDue();
        assertThat(jobs(id).getFirst()).containsEntry("status", "PENDING").containsEntry("attempt_count", 1)
                .containsEntry("last_error", "Keycloak answered 404 (read the user)");
    }

    @Test
    void e1_unreachableKeycloakOrWrongSecret_reasonHasNoSecret() throws Exception {
        assertThatThrownBy(() -> client(url(), "wrong-secret").grant(UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(ProvisioningException.class).hasMessage("Keycloak answered 401 (get a token)");
        int closedPort;
        try (var socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        assertThatThrownBy(() -> client("http://localhost:" + closedPort, TEST_SECRET)
                .grant(UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(ProvisioningException.class).hasMessageStartingWith("Keycloak call failed: ")
                .hasMessageEndingWith("(get a token)");
        assertThat(properties.toString()).doesNotContain(TEST_SECRET);
    }

    private KeycloakSellerAccess client(String url, String secret) {
        var p = properties;
        return new KeycloakSellerAccess(RestClient.builder(), new ProvisioningProperties(url, p.realm(), p.clientId(),
                secret, p.connectTimeout(), p.readTimeout(), p.batchSize(), p.maxAttempts(), p.initialBackoff(),
                p.maxBackoff()));
    }
}
