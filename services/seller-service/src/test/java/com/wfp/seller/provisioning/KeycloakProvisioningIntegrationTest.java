package com.wfp.seller.provisioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.seller.provisioning.SellerAccessGranter.ProvisioningException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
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
        return claims(email, "pw");
    }

    private JsonNode claims(String email, String password) {
        String payload = login("warehouse", "dev-cli", email, password).split("\\.")[1];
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

    private String asClient(String clientId) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", TEST_SECRET);
        return "Bearer " + json.readTree(http.post().uri(url() + "/realms/warehouse/protocol/openid-connect/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(String.class))
                .path("access_token").asString();
    }

    /** The status of one Admin API call below the realm; a refusal is an answer here, not an exception. */
    private int status(String token, HttpMethod method, String path, Object body) {
        var request = http.method(method).uri(url() + "/admin/realms/warehouse" + path)
                .header(HttpHeaders.AUTHORIZATION, token);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(json.writeValueAsString(body));
        }
        return request.exchange((sent, answer) -> answer.getStatusCode().value());
    }

    private JsonNode get(String token, String path) {
        return json.readTree(http.get().uri(url() + "/admin/realms/warehouse" + path)
                .header(HttpHeaders.AUTHORIZATION, token).retrieve().body(String.class));
    }

    private JsonNode adminGet(String path) {
        return get(asAdmin(), path);
    }

    private static Map<String, String> reference(JsonNode role) {
        return Map.of("id", role.path("id").asString(), "name", role.path("name").asString());
    }

    private Map<String, String> realmRole(String name) {
        return reference(adminGet("/roles/" + name));
    }

    private String clientUuid(String clientId) {
        return adminGet("/clients?clientId=" + clientId).get(0).path("id").asString();
    }

    private static List<String> names(JsonNode representations) {
        List<String> names = new ArrayList<>();
        representations.forEach(representation -> names.add(representation.path("name").asString()));
        return names;
    }

    /** The service account of a client, whose own role mappings an attacker would try first. */
    private String serviceAccountOf(String clientId) {
        return "/users/" + adminGet("/clients/" + clientUuid(clientId) + "/service-account-user").path("id").asString();
    }

    private List<Map<String, String>> clientRole(String clientId, String role) {
        return List.of(reference(adminGet("/clients/" + clientUuid(clientId) + "/roles/" + role)));
    }

    private static final String ADMIN_ROLES = "/users/00000000-0000-7000-8000-000000000202/role-mappings/realm";

    @Test
    void adr0017b1_theSellerClientSetsSellerIdAndMapsSeller() {
        String client = asClient("seller-provisioning");
        UUID applicant = register("c-" + UUID.randomUUID() + "@example.test");
        String mappings = "/users/" + applicant + "/role-mappings/realm";

        Map<String, Object> change = Map.of("username", user(applicant).path("username").asString(),
                "attributes", Map.of("seller_id", List.of(UUID.randomUUID().toString())));
        assertThat(status(client, HttpMethod.PUT, "/users/" + applicant, change)).isEqualTo(204);
        assertThat(status(client, HttpMethod.POST, mappings, List.of(realmRole("SELLER")))).isEqualTo(204);
        assertThat(names(adminGet(mappings))).contains("SELLER");
    }

    /**
     * What the narrowing of #68 took away: each of these calls succeeds, or offers more, with the realm export from
     * before it ({@code realm-management/manage-users}, no fine-grained permissions).
     */
    @Test
    void adr0017b1_refusedSinceTheNarrowing() {
        String client = asClient("seller-provisioning");
        UUID applicant = register("d-" + UUID.randomUUID() + "@example.test");
        String user = "/users/" + applicant + "/role-mappings";
        String own = serviceAccountOf("seller-provisioning") + "/role-mappings";

        for (String role : List.of("ADMIN", "WAREHOUSE_MANAGER", "WAREHOUSE_WORKER", "SERVICE")) {
            var body = List.of(realmRole(role));
            assertThat(status(client, HttpMethod.POST, user + "/realm", body)).as(role).isEqualTo(403);
            assertThat(status(client, HttpMethod.POST, own + "/realm", body)).as("own " + role).isEqualTo(403);
        }
        assertThat(names(get(client, user + "/realm/available"))).containsExactly("SELLER");
        // a role of a client other than realm-management
        String broker = "/clients/" + clientUuid("broker");
        var readToken = clientRole("broker", "read-token");
        assertThat(status(client, HttpMethod.POST, user + broker, readToken)).isEqualTo(403);
        assertThat(status(client, HttpMethod.POST, own + broker, readToken)).as("own").isEqualTo(403);
        // the Admin's role cannot be taken away either
        assertThat(status(client, HttpMethod.DELETE, ADMIN_ROLES, List.of(realmRole("ADMIN")))).isEqualTo(403);
        assertThat(status(client, HttpMethod.POST, "/groups", Map.of("name", "evil"))).isEqualTo(403);
    }

    /**
     * Guards that do not tell the two realm exports apart: Keycloak refused these calls before the narrowing too, and
     * they must stay refused.
     */
    @Test
    void adr0017b1_refusedBeforeAndAfter_realmClientRoleConfigurationAndImpersonation() {
        String client = asClient("seller-provisioning");
        UUID applicant = register("e-" + UUID.randomUUID() + "@example.test");
        String own = serviceAccountOf("seller-provisioning") + "/role-mappings";
        JsonNode realm = adminGet("");
        String spa = "/clients/" + clientUuid("warehouse-spa");
        String management = "/clients/" + clientUuid("realm-management");

        Map<String, Integer> answers = new LinkedHashMap<>();
        for (String role : List.of("realm-admin", "manage-users", "manage-realm")) {
            answers.put("map own " + role, status(client, HttpMethod.POST, own + management,
                    clientRole("realm-management", role)));
        }
        answers.put("impersonate a user", status(client, HttpMethod.POST, "/users/" + applicant + "/impersonation", null));
        answers.put("update the realm", status(client, HttpMethod.PUT, "", Map.of("displayName", "changed")));
        answers.put("create a client", status(client, HttpMethod.POST, "/clients", Map.of("clientId", "evil")));
        answers.put("update a client", status(client, HttpMethod.PUT, spa, Map.of("clientId", "warehouse-spa")));
        answers.put("delete a client", status(client, HttpMethod.DELETE, spa, null));
        answers.put("create a role", status(client, HttpMethod.POST, "/roles", Map.of("name", "EVIL")));
        answers.put("update a role", status(client, HttpMethod.PUT, "/roles/SELLER", Map.of("name", "SELLER")));
        answers.put("add a composite", status(client, HttpMethod.POST, "/roles/SELLER/composites",
                List.of(realmRole("ADMIN"))));
        answers.put("delete a role", status(client, HttpMethod.DELETE, "/roles/SERVICE", null));
        answers.put("change the user profile", status(client, HttpMethod.PUT, "/users/profile",
                Map.of("attributes", List.of(Map.of("name", "username"), Map.of("name", "email")))));

        assertThat(answers).allSatisfy((call, status) -> assertThat(status).as(call).isEqualTo(403));
        assertThat(adminGet("").path("displayName")).isEqualTo(realm.path("displayName"));
    }

    /** Both provisioning clients share the permission on all users (#84); staff provisioning must keep working. */
    @Test
    void adr0017b1_theStaffClientStillProvisionsStaff() {
        String client = asClient("warehouse-provisioning");
        String username = "staff-" + UUID.randomUUID();
        assertThat(status(client, HttpMethod.POST, "/users", Map.of("username", username, "enabled", true,
                "attributes", Map.of("staff_record_id", List.of(UUID.randomUUID().toString()))))).isEqualTo(201);
        String user = "/users/" + get(client, "/users?exact=true&username=" + username).get(0).path("id").asString();
        // the client cannot read the realm's roles: it takes them from the roles it may map to the user
        JsonNode available = get(client, user + "/role-mappings/realm/available");
        assertThat(names(available)).containsExactlyInAnyOrder("WAREHOUSE_WORKER", "WAREHOUSE_MANAGER");
        for (JsonNode offered : available) {
            String role = offered.path("name").asString();
            var body = List.of(reference(offered));
            assertThat(status(client, HttpMethod.POST, user + "/role-mappings/realm", body)).as(role).isEqualTo(204);
            assertThat(status(client, HttpMethod.DELETE, user + "/role-mappings/realm", body)).as(role).isEqualTo(204);
        }
        assertThat(status(client, HttpMethod.PUT, user + "/reset-password",
                Map.of("type", "password", "value", "one-time", "temporary", true))).isEqualTo(204);
        assertThat(status(client, HttpMethod.PUT, user, Map.of("username", username, "enabled", false)))
                .isEqualTo(204);
        assertThat(status(client, HttpMethod.POST, user + "/logout", null)).isEqualTo(204);
    }

    private static final String PROTECTED_GROUP = "/groups/00000000-0000-7000-8000-000000000501";

    /** The calls that would take over or remove an account; all answers are refusals on a protected one. */
    private Map<String, Integer> takeOver(String token, String user) {
        var password = Map.of("type", "password", "value", "stolen-secret-attempt", "temporary", false);
        Map<String, Integer> answers = new LinkedHashMap<>();
        answers.put("reset the password", status(token, HttpMethod.PUT, user + "/reset-password", password));
        answers.put("put credentials", status(token, HttpMethod.PUT, user, Map.of("credentials", List.of(password))));
        answers.put("change the e-mail address",
                status(token, HttpMethod.PUT, user, Map.of("email", "taken.over@example.test")));
        answers.put("disable", status(token, HttpMethod.PUT, user, Map.of("enabled", false)));
        answers.put("delete", status(token, HttpMethod.DELETE, user, null));
        answers.put("remove from the group", status(token, HttpMethod.DELETE, user + PROTECTED_GROUP, null));
        return answers;
    }

    /** The Admin and the service accounts of the export are marked by the group {@code protected-accounts} (#229). */
    @Test
    void issue229_theSellerClientCannotTakeOverAProtectedAccount() {
        List<String> targets = List.of("/users/00000000-0000-7000-8000-000000000202",
                serviceAccountOf("seller-service"), serviceAccountOf("seller-provisioning"),
                serviceAccountOf("warehouse-provisioning"));
        List<JsonNode> before = targets.stream().map(this::adminGet).toList();
        String client = asClient("seller-provisioning");

        for (String target : targets) {
            assertThat(takeOver(client, target)).as(target)
                    .allSatisfy((call, status) -> assertThat(status).as(call).isEqualTo(403));
        }
        assertThat(status(client, HttpMethod.PUT, PROTECTED_GROUP, Map.of("name", "renamed"))).isEqualTo(403);
        assertThat(status(client, HttpMethod.DELETE, PROTECTED_GROUP, null)).isEqualTo(403);
        assertThat(targets.stream().map(this::adminGet).toList()).isEqualTo(before);
        assertThat(roles(claims("admin@example.test", "admin-dev-only"))).contains("ADMIN");
    }

    /** It is the group that protects, and provisioning a protected account fails like any refusal of Keycloak. */
    @Test
    void issue229_anAccountPutIntoTheGroupIsNoLongerProvisioned() {
        UUID account = register("f-" + UUID.randomUUID() + "@example.test");
        String user = "/users/" + account;
        String client = asClient("seller-provisioning");
        var password = Map.of("type", "password", "value", "pw", "temporary", false);
        assertThat(status(client, HttpMethod.PUT, user + "/reset-password", password)).isEqualTo(204);

        assertThat(status(asAdmin(), HttpMethod.PUT, user + PROTECTED_GROUP, null)).isEqualTo(204);

        assertThat(status(client, HttpMethod.PUT, user + "/reset-password", password)).isEqualTo(403);
        assertThatThrownBy(() -> granter.grant(account, UUID.randomUUID()))
                .isInstanceOf(ProvisioningException.class).hasMessage("Keycloak answered 403 (read the user)");
    }

    private KeycloakSellerAccess client(String url, String secret) {
        var p = properties;
        return new KeycloakSellerAccess(RestClient.builder(), new ProvisioningProperties(url, p.realm(), p.clientId(),
                secret, p.connectTimeout(), p.readTimeout(), p.batchSize(), p.maxAttempts(), p.initialBackoff(),
                p.maxBackoff()));
    }
}
