package com.wfp.warehouse.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;

/**
 * UC-WAREHOUSE-010 to 017 and the permissions of the client {@code warehouse-provisioning} (ADR-0017 B1) against a
 * real Keycloak with the realm export of {@code infra/}.
 */
@ExtendWith(OutputCaptureExtension.class)
class KeycloakStaffIntegrationTest extends StaffTestBase {

    private static final String REALM_FILE = "../../infra/keycloak/warehouse-realm.json";
    private static final String TEST_SECRET = "test-only";
    private static final String OWN_PASSWORD = "own-password-of-the-test";
    private static final String ADMIN_PASSWORD = "console-password-of-the-test";
    private static final GenericContainer<?> KEYCLOAK = keycloak();
    private static final List<String> VERBOSE = List.of("com.wfp", "org.springframework.web",
            "org.springframework.jdbc", "org.springframework.http", "org.springframework.security");

    @MockitoSpyBean StaffIdentityProvider identityProvider;
    @Autowired LoggingSystem logging;
    @Autowired StaffSyncWorker worker;

    // HTTP/1.1: the upgrade attempt of the default client now and then fails against Keycloak
    private final RestClient http = RestClient.builder().requestFactory(new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build())).build();

    private static GenericContainer<?> keycloak() {
        var container = new GenericContainer<>("quay.io/keycloak/keycloak:26.4.0")
                .withCommand("start-dev", "--import-realm")
                .withCopyFileToContainer(MountableFile.forHostPath(REALM_FILE),
                        "/opt/keycloak/data/import/warehouse-realm.json")
                .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin").withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", ADMIN_PASSWORD)
                // a shorter start: no optimizing compiler for the few requests of this test
                .withEnv("JAVA_OPTS_APPEND", "-XX:TieredStopAtLevel=1")
                .withExposedPorts(8080)
                .waitingFor(Wait.forHttp("/realms/warehouse").forPort(8080).withStartupTimeout(Duration.ofMinutes(5)));
        // every client secret of the realm export is a placeholder
        try {
            var secrets = Pattern.compile("\\$\\{(\\w+_SECRET)}").matcher(Files.readString(Path.of(REALM_FILE)));
            while (secrets.find()) {
                container.withEnv(secrets.group(1), TEST_SECRET);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return container;
    }

    @DynamicPropertySource
    static void keycloakProperties(DynamicPropertyRegistry registry) {
        KEYCLOAK.start();
        registry.add("warehouse.provisioning.keycloak-url", KeycloakStaffIntegrationTest::url);
        registry.add("warehouse.provisioning.client-secret", () -> TEST_SECRET);
        // the first requests to a Keycloak that has just started are slow
        registry.add("warehouse.provisioning.read-timeout", () -> "30s");
    }

    @AfterAll
    static void stopKeycloak() {
        KEYCLOAK.stop();
    }

    private static String url() {
        return "http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080);
    }

    @BeforeEach
    void logEverythingThatCouldHoldABody() {
        VERBOSE.forEach(logger -> logging.setLogLevel(logger, LogLevel.TRACE));
    }

    @AfterEach
    void restoreLogging() {
        VERBOSE.forEach(logger -> logging.setLogLevel(logger, null));
    }

    private String asAdmin() {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "password");
        form.add("client_id", "admin-cli");
        form.add("username", "admin");
        form.add("password", ADMIN_PASSWORD);
        return "Bearer " + json.readTree(http.post().uri(url() + "/realms/master/protocol/openid-connect/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(String.class))
                .path("access_token").asString();
    }

    private JsonNode keycloakGet(String path) {
        return json.readTree(http.get().uri(url() + "/admin/realms/warehouse" + path)
                .header(HttpHeaders.AUTHORIZATION, asAdmin()).retrieve().body(String.class));
    }

    private JsonNode keycloakUser(String username) {
        JsonNode found = keycloakGet("/users?exact=true&username=" + username);
        return found.isEmpty() ? null : found.get(0);
    }

    private UUID register(Map<String, Object> user) {
        var location = http.post().uri(url() + "/admin/realms/warehouse/users")
                .header(HttpHeaders.AUTHORIZATION, asAdmin()).contentType(MediaType.APPLICATION_JSON).body(user)
                .retrieve().toBodilessEntity().getHeaders().getLocation();
        return UUID.fromString(location.getPath().substring(location.getPath().lastIndexOf('/') + 1));
    }

    /** The answer of the password grant, as status and body. */
    private String signIn(String username, String password) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "password");
        form.add("client_id", "dev-cli");
        form.add("username", username);
        form.add("password", password);
        return http.post().uri(url() + "/realms/warehouse/protocol/openid-connect/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
                .exchange((sent, answer) -> answer.getStatusCode().value() + " "
                        + new String(answer.getBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
    }

    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(value -> values.add(value.asString()));
        return values;
    }

    private List<String> rolesOf(JsonNode user) {
        List<String> names = new ArrayList<>();
        keycloakGet("/users/" + user.path("id").asString() + "/role-mappings/realm")
                .forEach(role -> names.add(role.path("name").asString()));
        return names;
    }

    /** Every column of every table as text. */
    private String databaseText() {
        var text = new StringBuilder();
        for (String table : jdbc.sql("SELECT tablename FROM pg_tables WHERE schemaname = 'public' "
                + "AND tablename <> 'flyway_schema_history'").query(String.class).list()) {
            jdbc.sql("SELECT t::text FROM " + table + " t").query(String.class).list().forEach(text::append);
        }
        // jsonb payloads in the text form of a row have doubled quotes, so they are added as they are
        jdbc.sql("SELECT payload::text FROM outbox_event").query(String.class).list().forEach(text::append);
        jdbc.sql("SELECT response_body::text FROM idempotency_record WHERE response_body IS NOT NULL")
                .query(String.class).list().forEach(text::append);
        return text.toString();
    }

    @Test
    void uc010_ac1_ac2_theUserHasRoleAttributesAndATemporaryPassword_whichIsNeitherStoredNorLogged(
            CapturedOutput output) throws Exception {
        var request = body("kc.manager", List.of(w1, w2));
        request.put("role", "WAREHOUSE_MANAGER");
        String key = UUID.randomUUID().toString();

        JsonNode created = read(create(admin, key, request).andExpect(status().isCreated()));
        String password = created.path("temporaryPassword").asString();

        JsonNode user = keycloakUser("kc.manager");
        assertThat(user.path("id").asString()).isEqualTo(member("kc.manager").get("keycloak_user_id").toString());
        assertThat(user.path("enabled").asBoolean()).isTrue();
        assertThat(user.path("email").asString()).isEqualTo("kc.manager@example.test");
        assertThat(strings(user.path("attributes").path("staff_record_id")))
                .containsExactly(created.path("id").asString());
        assertThat(strings(user.path("attributes").path("warehouse_ids")))
                .containsExactlyInAnyOrder(w1.toString(), w2.toString());
        assertThat(rolesOf(user)).contains("WAREHOUSE_MANAGER")
                .doesNotContain("WAREHOUSE_WORKER", "ADMIN", "SELLER");
        assertThat(strings(user.path("requiredActions"))).contains("UPDATE_PASSWORD");
        create(admin, key, request).andExpect(status().isCreated())
                .andExpect(jsonPath("$.temporaryPassword").doesNotExist());

        assertThat(password).hasSize(TemporaryPasswords.LENGTH);
        assertThat(databaseText()).contains("kc.manager").doesNotContain(password);
        // the capture does see the verbose log of the calls
        assertThat(output.getAll()).contains("Writing [Credential[hidden]]", "Writing [StaffMemberCreatedResponse")
                .doesNotContain(password).doesNotContain(TEST_SECRET);
        // the password is right, but has to be changed first; last, because this call of the test logs it
        assertThat(signIn("kc.manager", password)).startsWith("400").contains("Account is not fully set up");
    }

    @Test
    void uc010_ac5_e6_aUsernameOfAnotherAccountIs409_theAccountIsUntouched() throws Exception {
        register(Map.of("username", "a.seller", "email", "a.seller@shop.test", "firstName", "A", "lastName", "S",
                "enabled", true));
        JsonNode before = keycloakUser("a.seller");

        create(admin, null, body("a.seller", List.of(w1))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USERNAME_TAKEN"));

        assertThat(keycloakUser("a.seller")).isEqualTo(before);
        assertThat(member("a.seller")).containsEntry("status", "PROVISIONING")
                .containsEntry("last_error_code", "USERNAME_TAKEN");
    }

    @Test
    void uc010_e7_anEmailOfAnotherAccountIs409() throws Exception {
        var request = body("new.name", List.of(w1));
        request.put("email", "seller@example.test");

        create(admin, null, request).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));

        assertThat(keycloakUser("new.name")).isNull();
        assertThat(member("new.name")).containsEntry("status", "PROVISIONING")
                .containsEntry("last_error_code", "EMAIL_TAKEN");
    }

    @Test
    void uc010_ac6_br3_aUserWithOurMarkerIsLinkedAndBroughtUpToDate() {
        UUID staffMember = UUID.randomUUID();
        var first = new StaffIdentityProvider.Account(staffMember, "half.done", "Old", "Name", "old@example.test",
                StaffRole.WAREHOUSE_MANAGER, List.of(w1));
        UUID user = identityProvider.provision(first, "First-password-1");

        var corrected = new StaffIdentityProvider.Account(staffMember, "half.done", "New", "Name", "new@example.test",
                StaffRole.WAREHOUSE_WORKER, List.of(w2));
        assertThat(identityProvider.provision(corrected, "Second-password-2")).isEqualTo(user);

        assertThat(keycloakGet("/users?exact=true&username=half.done")).hasSize(1);
        JsonNode after = keycloakUser("half.done");
        assertThat(after.path("firstName").asString()).isEqualTo("New");
        assertThat(after.path("email").asString()).isEqualTo("new@example.test");
        assertThat(strings(after.path("attributes").path("warehouse_ids"))).containsExactly(w2.toString());
        assertThat(rolesOf(after)).contains("WAREHOUSE_WORKER").doesNotContain("WAREHOUSE_MANAGER");
        assertThat(signIn("half.done", "Second-password-2")).contains("Account is not fully set up");
        assertThat(signIn("half.done", "First-password-1")).startsWith("401");
    }

    // ----- UC-WAREHOUSE-012 to 017 -----

    /** A member created through the API who has chosen a password of their own. */
    private UUID signedUp(String username, List<UUID> warehouses) throws Exception {
        UUID id = UUID.fromString(read(create(admin, null, body(username, warehouses)).andExpect(status().isCreated()))
                .path("id").asString());
        http.put().uri(url() + "/admin/realms/warehouse/users/" + keycloakUser(username).path("id").asString()
                        + "/reset-password")
                .header(HttpHeaders.AUTHORIZATION, asAdmin()).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("type", "password", "value", OWN_PASSWORD, "temporary", false))
                .retrieve().toBodilessEntity();
        return id;
    }

    private JsonNode tokens(String username) {
        String answer = signIn(username, OWN_PASSWORD);
        assertThat(answer).startsWith("200");
        return json.readTree(answer.substring(4));
    }

    private String refresh(String refreshToken) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "refresh_token");
        form.add("client_id", "dev-cli");
        form.add("refresh_token", refreshToken);
        return http.post().uri(url() + "/realms/warehouse/protocol/openid-connect/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
                .exchange((sent, answer) -> String.valueOf(answer.getStatusCode().value()));
    }

    private void change(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
                        Object body) throws Exception {
        request.header(HttpHeaders.AUTHORIZATION, admin);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        mvc.perform(request).andExpect(status().isOk());
    }

    private Map<String, Object> update(String username, String email, String role, long version) {
        return Map.of("firstName", "Janet", "lastName", "Roe", "username", username, "email", email, "role", role,
                "version", version);
    }

    @Test
    void uc017_ac1_ac2_ac7_namesEmailRoleAndWarehousesReachKeycloak(CapturedOutput output) throws Exception {
        UUID id = signedUp("kc.changed", List.of(w1));

        change(put(PATH + "/" + id), update("kc.changed", "new.mail@example.test", "WAREHOUSE_MANAGER", 1));
        change(put(PATH + "/" + id + "/warehouses"), Map.of("warehouseIds", List.of(w2), "version", 2));
        assertThat(worker.processDue()).isEqualTo(1);

        JsonNode user = keycloakUser("kc.changed");
        assertThat(user.path("firstName").asString()).isEqualTo("Janet");
        assertThat(user.path("lastName").asString()).isEqualTo("Roe");
        assertThat(user.path("email").asString()).isEqualTo("new.mail@example.test");
        assertThat(user.path("enabled").asBoolean()).isTrue();
        assertThat(strings(user.path("attributes").path("staff_record_id"))).containsExactly(id.toString());
        assertThat(strings(user.path("attributes").path("warehouse_ids"))).containsExactly(w2.toString());
        assertThat(rolesOf(user)).contains("WAREHOUSE_MANAGER").doesNotContain("WAREHOUSE_WORKER");
        String payload = tokens("kc.changed").path("access_token").asString().split("\\.")[1];
        assertThat(strings(json.readTree(java.util.Base64.getUrlDecoder().decode(payload)).path("warehouse_ids")))
                .containsExactly(w2.toString());
        assertThat(member("kc.changed")).containsEntry("sync_status", "SYNCED").containsEntry("version", 3L);
        assertThat(output.getAll()).doesNotContain(TEST_SECRET);
    }

    @Test
    void uc017_ac3_uc014_ac1_ac4_deactivationDisablesAndLogsOut_reactivationEnables() throws Exception {
        UUID id = signedUp("kc.leaver", List.of(w1));
        String refreshToken = tokens("kc.leaver").path("refresh_token").asString();
        String userId = keycloakUser("kc.leaver").path("id").asString();
        assertThat(keycloakGet("/users/" + userId + "/sessions")).isNotEmpty();

        change(post(PATH + "/" + id + "/deactivate"), null);
        worker.processDue();

        assertThat(keycloakUser("kc.leaver").path("enabled").asBoolean()).isFalse();
        assertThat(keycloakGet("/users/" + userId + "/sessions")).isEmpty();
        assertThat(refresh(refreshToken)).isEqualTo("400");
        assertThat(member("kc.leaver")).containsEntry("sync_status", "SYNCED");

        change(post(PATH + "/" + id + "/reactivate"), null);
        worker.processDue();

        assertThat(keycloakUser("kc.leaver").path("enabled").asBoolean()).isTrue();
        tokens("kc.leaver");
        // the old session stays gone
        assertThat(refresh(refreshToken)).isEqualTo("400");
    }

    @Test
    void uc012_br4_anEmailOfAnotherAccountIsASyncError_theRestIsPushed() throws Exception {
        UUID id = signedUp("kc.clash", List.of(w1));

        change(put(PATH + "/" + id), update("kc.clash", "seller@example.test", "WAREHOUSE_MANAGER", 1));
        change(post(PATH + "/" + id + "/deactivate"), null);
        worker.processDue();

        JsonNode user = keycloakUser("kc.clash");
        assertThat(user.path("enabled").asBoolean()).isFalse();
        assertThat(user.path("email").asString()).isEqualTo("kc.clash@example.test");
        assertThat(rolesOf(user)).contains("WAREHOUSE_MANAGER").doesNotContain("WAREHOUSE_WORKER");
        assertThat(member("kc.clash")).containsEntry("sync_status", "PENDING")
                .containsEntry("last_error_code", "EMAIL_TAKEN").containsEntry("attempts", 1);
    }

    // ----- UC-WAREHOUSE-015 and 016 -----

    private ResultActions action(Object id, String action, String key) throws Exception {
        var request = post(PATH + "/" + id + "/" + action).header(HttpHeaders.AUTHORIZATION, admin);
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mvc.perform(request);
    }

    private void makePermanent(String username) {
        http.put().uri(url() + "/admin/realms/warehouse/users/" + keycloakUser(username).path("id").asString()
                        + "/reset-password")
                .header(HttpHeaders.AUTHORIZATION, asAdmin()).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("type", "password", "value", OWN_PASSWORD, "temporary", false))
                .retrieve().toBodilessEntity();
    }

    /** Creates through the API and lets the creation fail after Keycloak has done all of it. */
    private UUID failedAfterKeycloak(String username) throws Exception {
        doAnswer(call -> {
            call.callRealMethod();
            throw new StaffIdentityProvider.IdentityProviderException("IDENTITY_PROVIDER_UNAVAILABLE", "cut off");
        }).when(identityProvider).provision(any(), any());
        create(admin, null, body(username, List.of(w1))).andExpect(status().isServiceUnavailable());
        reset(identityProvider);
        assertThat(keycloakUser(username)).isNotNull();
        return (UUID) member(username).get("id");
    }

    @Test
    void uc015_ac1_ac2_ac3_ac6_aResetForcesAChange_endsTheSessions_andIsNeitherStoredNorLogged(CapturedOutput output)
            throws Exception {
        UUID id = signedUp("kc.reset", List.of(w1));
        String refreshToken = tokens("kc.reset").path("refresh_token").asString();
        String userId = keycloakUser("kc.reset").path("id").asString();
        String key = UUID.randomUUID().toString();

        String password = read(action(id, "reset-password", key).andExpect(status().isOk()))
                .path("temporaryPassword").asString();

        assertThat(keycloakGet("/users/" + userId + "/sessions")).isEmpty();
        assertThat(refresh(refreshToken)).isEqualTo("400");
        assertThat(strings(keycloakUser("kc.reset").path("requiredActions"))).contains("UPDATE_PASSWORD");
        action(id, "reset-password", key).andExpect(status().isOk())
                .andExpect(jsonPath("$.temporaryPassword").doesNotExist());
        assertThat(password).hasSize(TemporaryPasswords.LENGTH);
        assertThat(databaseText()).contains("STAFF_PASSWORD_RESET").doesNotContain(password);
        assertThat(output.getAll()).contains("Writing [Credential[hidden]]", "Writing [StaffPasswordResetResponse")
                .doesNotContain(password).doesNotContain(TEST_SECRET);

        // last, because the sign-ins of the test log what they send
        assertThat(signIn("kc.reset", OWN_PASSWORD)).startsWith("401");
        assertThat(signIn("kc.reset", password)).startsWith("400").contains("Account is not fully set up");
    }

    @Test
    void uc015_ac3_aReplayDoesNotTouchTheSessionsOrThePassword() throws Exception {
        UUID id = signedUp("kc.replay", List.of(w1));
        String key = UUID.randomUUID().toString();
        action(id, "reset-password", key).andExpect(status().isOk());
        makePermanent("kc.replay");
        String refreshToken = tokens("kc.replay").path("refresh_token").asString();

        action(id, "reset-password", key).andExpect(status().isOk());

        assertThat(refresh(refreshToken)).isEqualTo("200");
        tokens("kc.replay");
    }

    @Test
    void uc016_ac1_ac2_ac3_aRetryLinksTheUserOfTheFailedAttempt_withANewPasswordNeitherStoredNorLogged(
            CapturedOutput output) throws Exception {
        UUID id = failedAfterKeycloak("kc.retry");
        String userId = keycloakUser("kc.retry").path("id").asString();
        String key = UUID.randomUUID().toString();

        JsonNode answer = read(action(id, "retry-provisioning", key).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.keycloakSyncStatus").value("SYNCED")));
        String password = answer.path("temporaryPassword").asString();
        action(id, "retry-provisioning", key).andExpect(status().isOk())
                .andExpect(jsonPath("$.temporaryPassword").doesNotExist());

        assertThat(keycloakGet("/users?exact=true&username=kc.retry")).hasSize(1);
        assertThat(keycloakUser("kc.retry").path("id").asString()).isEqualTo(userId);
        assertThat(member("kc.retry").get("keycloak_user_id")).hasToString(userId);
        assertThat(databaseText()).contains("STAFF_MEMBER_CREATED").doesNotContain(password);
        assertThat(output.getAll()).contains("Writing [Credential[hidden]]", "Writing [StaffMemberCreatedResponse")
                .doesNotContain(password).doesNotContain(TEST_SECRET);
        // the replay left the first password in place
        assertThat(signIn("kc.retry", password)).startsWith("400").contains("Account is not fully set up");
    }

    @Test
    void uc016_issue81_aRetryAfterAUsernameCorrectionDeletesTheLeftOverUser_andNoOther() throws Exception {
        UUID id = failedAfterKeycloak("kc.typo");
        // carries the marker of somebody else, so it is nobody's left over here
        register(Map.of("username", "kc.bystander", "email", "kc.bystander@example.test", "firstName", "B",
                "lastName", "Y", "enabled", true,
                "attributes", Map.of("staff_record_id", List.of(UUID.randomUUID().toString()))));
        JsonNode bystander = keycloakUser("kc.bystander");
        var corrected = new java.util.LinkedHashMap<>(update("kc.fixed", "kc.typo@example.test",
                "WAREHOUSE_WORKER", 0));
        change(put(PATH + "/" + id), corrected);

        String password = read(action(id, "retry-provisioning", null).andExpect(status().isOk()))
                .path("temporaryPassword").asString();

        assertThat(keycloakUser("kc.typo")).isNull();
        assertThat(keycloakUser("kc.bystander")).isEqualTo(bystander);
        JsonNode marked = keycloakGet("/users?q=staff_record_id:" + id);
        assertThat(marked).hasSize(1);
        assertThat(marked.get(0).path("username").asString()).isEqualTo("kc.fixed");
        // the e-mail address of the left over user was free again
        assertThat(marked.get(0).path("email").asString()).isEqualTo("kc.typo@example.test");
        assertThat(signIn("kc.fixed", password)).startsWith("400").contains("Account is not fully set up");
    }

    @Test
    void uc016_ac4_theRepairPushUndoesAManualChangeInKeycloak() throws Exception {
        UUID id = signedUp("kc.repair", List.of(w1));
        String userId = keycloakUser("kc.repair").path("id").asString();
        Map<String, Object> manual = new java.util.HashMap<>();
        manual.put("username", "kc.repair");
        manual.put("enabled", false);
        manual.put("firstName", "Changed");
        manual.put("lastName", "Doe");
        manual.put("email", "kc.repair@example.test");
        manual.put("attributes", Map.of("staff_record_id", List.of(id.toString())));
        http.put().uri(url() + "/admin/realms/warehouse/users/" + userId)
                .header(HttpHeaders.AUTHORIZATION, asAdmin()).contentType(MediaType.APPLICATION_JSON).body(manual)
                .retrieve().toBodilessEntity();

        action(id, "retry-provisioning", null).andExpect(status().isOk());
        assertThat(worker.processDue()).isEqualTo(1);

        JsonNode user = keycloakUser("kc.repair");
        assertThat(user.path("enabled").asBoolean()).isTrue();
        assertThat(user.path("firstName").asString()).isEqualTo("Jane");
        assertThat(strings(user.path("attributes").path("warehouse_ids"))).containsExactly(w1.toString());
    }

    // ----- ADR-0017 B1: what the client warehouse-provisioning may do -----

    private static final List<String> STAFF_ROLES = List.of("WAREHOUSE_WORKER", "WAREHOUSE_MANAGER");
    private static final String SAMPLE_ADMIN = "/users/00000000-0000-7000-8000-000000000202";

    private String asProvisioningClient() {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", "warehouse-provisioning");
        form.add("client_secret", TEST_SECRET);
        return "Bearer " + json.readTree(http.post().uri(url() + "/realms/warehouse/protocol/openid-connect/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(String.class))
                .path("access_token").asString();
    }

    /** The status of one Admin API call below the realm; a refusal is an answer here, not an exception. */
    private int statusOf(String token, HttpMethod method, String path, Object body) {
        var request = http.method(method).uri(url() + "/admin/realms/warehouse" + path)
                .header(HttpHeaders.AUTHORIZATION, token);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(json.writeValueAsString(body));
        }
        return request.exchange((sent, answer) -> answer.getStatusCode().value());
    }

    private static Map<String, String> reference(JsonNode representation) {
        return Map.of("id", representation.path("id").asString(), "name", representation.path("name").asString());
    }

    private Map<String, String> realmRole(String name) {
        return reference(keycloakGet("/roles/" + name));
    }

    private String clientPath(String clientId) {
        return "/clients/" + keycloakGet("/clients?clientId=" + clientId).get(0).path("id").asString();
    }

    private static List<String> names(JsonNode representations) {
        List<String> names = new ArrayList<>();
        representations.forEach(representation -> names.add(representation.path("name").asString()));
        return names;
    }

    private UUID bareUser(String username) {
        return register(Map.of("username", username, "enabled", true));
    }

    @Test
    void adr0017b1_issue84_theClientMapsTheTwoStaffRolesAndNoOther() {
        String user = "/users/" + bareUser("b1.roles");
        String own = "/users/" + keycloakGet(clientPath("warehouse-provisioning") + "/service-account-user")
                .path("id").asString();
        String client = asProvisioningClient();

        Map<String, Integer> answers = new java.util.LinkedHashMap<>();
        for (String role : List.of("ADMIN", "SELLER", "SERVICE")) {
            var body = List.of(realmRole(role));
            answers.put("map " + role, statusOf(client, HttpMethod.POST, user + "/role-mappings/realm", body));
            answers.put("map own " + role, statusOf(client, HttpMethod.POST, own + "/role-mappings/realm", body));
        }
        answers.put("remove ADMIN of an Admin", statusOf(client, HttpMethod.DELETE,
                SAMPLE_ADMIN + "/role-mappings/realm", List.of(realmRole("ADMIN"))));
        String management = clientPath("realm-management");
        for (String role : List.of("realm-admin", "manage-users", "manage-realm")) {
            var body = List.of(reference(keycloakGet(management + "/roles/" + role)));
            answers.put("map own " + role, statusOf(client, HttpMethod.POST,
                    own + "/role-mappings" + management, body));
        }

        assertThat(answers).allSatisfy((call, status) -> assertThat(status).as(call).isEqualTo(403));
        assertThat(names(json.readTree(http.get()
                .uri(url() + "/admin/realms/warehouse" + user + "/role-mappings/realm/available")
                .header(HttpHeaders.AUTHORIZATION, client).retrieve().body(String.class))))
                .containsExactlyInAnyOrderElementsOf(STAFF_ROLES);
        for (String role : STAFF_ROLES) {
            var body = List.of(realmRole(role));
            assertThat(statusOf(client, HttpMethod.POST, user + "/role-mappings/realm", body)).as(role).isEqualTo(204);
            assertThat(statusOf(client, HttpMethod.DELETE, user + "/role-mappings/realm", body)).as(role)
                    .isEqualTo(204);
        }
    }

    /** A group that carries {@code ADMIN}, as if somebody had set it up in the console. Returns its ID. */
    private String groupOfAdmins(String name) {
        var location = http.post().uri(url() + "/admin/realms/warehouse/groups")
                .header(HttpHeaders.AUTHORIZATION, asAdmin()).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", name)).retrieve().toBodilessEntity().getHeaders().getLocation().getPath();
        String group = location.substring(location.lastIndexOf('/') + 1);
        assertThat(statusOf(asAdmin(), HttpMethod.POST, "/groups/" + group + "/role-mappings/realm",
                List.of(realmRole("ADMIN")))).isEqualTo(204);
        return group;
    }

    /** The realm roles the user ends up with, through its own mappings, composites and groups. */
    private List<String> effectiveRoles(String username) {
        return names(keycloakGet("/users/" + keycloakUser(username).path("id").asString()
                + "/role-mappings/realm/composite"));
    }

    /** The ways to {@code ADMIN} that do not go through the role mappings of a user. */
    @Test
    void adr0017b1_issue84_noCompositeNoLaterGroupAndNoRoleNamesGiveAdmin() {
        String group = groupOfAdmins("b1-later");
        String user = "/users/" + bareUser("b1.indirect");
        String client = asProvisioningClient();

        assertThat(statusOf(client, HttpMethod.PUT, user + "/groups/" + group, null)).isEqualTo(403);
        assertThat(statusOf(client, HttpMethod.POST, "/groups/" + group + "/role-mappings/realm",
                List.of(realmRole("ADMIN")))).isEqualTo(403);
        for (String role : STAFF_ROLES) {
            assertThat(statusOf(client, HttpMethod.POST, "/roles/" + role + "/composites",
                    List.of(realmRole("ADMIN")))).as(role).isEqualTo(403);
        }
        // Keycloak accepts these and ignores the role names and, in an update, the groups
        var clientRoles = Map.of("realm-management", List.of("realm-admin"));
        assertThat(statusOf(client, HttpMethod.POST, "/users", Map.of("username", "b1.created", "enabled", true,
                "realmRoles", List.of("ADMIN"), "clientRoles", clientRoles))).isEqualTo(201);
        assertThat(statusOf(client, HttpMethod.PUT, user, Map.of("username", "b1.indirect",
                "realmRoles", List.of("ADMIN"), "clientRoles", clientRoles, "groups", List.of("/b1-later"))))
                .isEqualTo(204);
        for (String username : List.of("b1.created", "b1.indirect")) {
            assertThat(effectiveRoles(username)).as(username).doesNotContain("ADMIN");
        }
        assertThat(keycloakGet("/groups/" + group + "/members")).isEmpty();
    }

    /**
     * A limit of Keycloak that no permission closes: a caller who may manage all users is not checked for the groups
     * of a user it creates. It is harmless only while no group carries a privileged role (infra/README.md), so no group
     * of the export carries any. If this test fails after a Keycloak upgrade, update the README.
     */
    @Test
    void adr0017b1_issue84_knownLimit_aUserCreatedIntoAGroupGetsTheRolesOfTheGroup() {
        String group = groupOfAdmins("b1-known-limit");
        try {
            assertThat(statusOf(asProvisioningClient(), HttpMethod.POST, "/users", Map.of("username", "b1.grouped",
                    "enabled", true, "groups", List.of("/b1-known-limit")))).isEqualTo(201);

            assertThat(effectiveRoles("b1.grouped")).contains("ADMIN");
        } finally {
            statusOf(asAdmin(), HttpMethod.DELETE, "/users/" + keycloakUser("b1.grouped").path("id").asString(),
                    null);
            statusOf(asAdmin(), HttpMethod.DELETE, "/groups/" + group, null);
        }
    }

    @Test
    void adr0017b1_issue84_configurationChangesAreRefused() {
        String user = "/users/" + bareUser("b1.config");
        JsonNode realm = keycloakGet("");
        String spa = clientPath("warehouse-spa");
        String permissions = clientPath("admin-permissions") + "/authz/resource-server";
        String client = asProvisioningClient();

        Map<String, Integer> answers = new java.util.LinkedHashMap<>();
        answers.put("read the realm roles", statusOf(client, HttpMethod.GET, "/roles/ADMIN", null));
        answers.put("update the realm", statusOf(client, HttpMethod.PUT, "", Map.of("displayName", "changed")));
        answers.put("create a client", statusOf(client, HttpMethod.POST, "/clients", Map.of("clientId", "evil")));
        answers.put("update a client", statusOf(client, HttpMethod.PUT, spa, Map.of("clientId", "warehouse-spa")));
        answers.put("delete a client", statusOf(client, HttpMethod.DELETE, spa, null));
        answers.put("create a role", statusOf(client, HttpMethod.POST, "/roles", Map.of("name", "EVIL")));
        answers.put("update a role", statusOf(client, HttpMethod.PUT, "/roles/WAREHOUSE_WORKER",
                Map.of("name", "WAREHOUSE_WORKER")));
        answers.put("delete a role", statusOf(client, HttpMethod.DELETE, "/roles/SERVICE", null));
        answers.put("create a group", statusOf(client, HttpMethod.POST, "/groups", Map.of("name", "evil")));
        answers.put("import users", statusOf(client, HttpMethod.POST, "/partialImport",
                Map.of("users", List.of(Map.of("username", "evil", "realmRoles", List.of("ADMIN"))))));
        answers.put("read the permissions", statusOf(client, HttpMethod.GET, permissions + "/policy", null));
        answers.put("add a policy", statusOf(client, HttpMethod.POST, permissions + "/policy/client",
                Map.of("name", "evil", "clients", List.of("warehouse-provisioning"))));
        answers.put("impersonate a user", statusOf(client, HttpMethod.POST, user + "/impersonation", null));
        answers.put("change the user profile", statusOf(client, HttpMethod.PUT, "/users/profile",
                Map.of("attributes", List.of(Map.of("name", "username"), Map.of("name", "email")))));

        assertThat(answers).allSatisfy((call, status) -> assertThat(status).as(call).isEqualTo(403));
        assertThat(keycloakGet("").path("displayName")).isEqualTo(realm.path("displayName"));
    }

    // ----- #229: accounts that the provisioning clients must not touch -----

    private static final String PROTECTED = "protected-accounts";
    private static final String PROTECTED_GROUP = "/groups/00000000-0000-7000-8000-000000000501";

    /** The calls that would take over or remove an account; all answers are refusals on a protected one. */
    private Map<String, Integer> takeOver(String token, String user) {
        var password = Map.of("type", "password", "value", "stolen-secret-attempt", "temporary", false);
        Map<String, Integer> answers = new java.util.LinkedHashMap<>();
        answers.put("reset the password", statusOf(token, HttpMethod.PUT, user + "/reset-password", password));
        answers.put("put credentials",
                statusOf(token, HttpMethod.PUT, user, Map.of("credentials", List.of(password))));
        answers.put("change the e-mail address",
                statusOf(token, HttpMethod.PUT, user, Map.of("email", "taken.over@example.test")));
        answers.put("disable", statusOf(token, HttpMethod.PUT, user, Map.of("enabled", false)));
        answers.put("delete", statusOf(token, HttpMethod.DELETE, user, null));
        answers.put("remove from the group", statusOf(token, HttpMethod.DELETE, user + PROTECTED_GROUP, null));
        return answers;
    }

    private String serviceAccountOf(String clientId) {
        return "/users/" + keycloakGet(clientPath(clientId) + "/service-account-user").path("id").asString();
    }

    @Test
    void issue229_theStaffClientCannotTakeOverAProtectedAccount() {
        List<String> targets = List.of(SAMPLE_ADMIN, serviceAccountOf("warehouse-service"),
                serviceAccountOf("warehouse-provisioning"), serviceAccountOf("seller-provisioning"));
        List<JsonNode> before = targets.stream().map(this::keycloakGet).toList();
        String client = asProvisioningClient();

        for (String target : targets) {
            assertThat(takeOver(client, target)).as(target)
                    .allSatisfy((call, status) -> assertThat(status).as(call).isEqualTo(403));
        }
        assertThat(statusOf(client, HttpMethod.PUT, PROTECTED_GROUP, Map.of("name", "renamed"))).isEqualTo(403);
        assertThat(statusOf(client, HttpMethod.DELETE, PROTECTED_GROUP, null)).isEqualTo(403);
        assertThat(targets.stream().map(this::keycloakGet).toList()).isEqualTo(before);
        assertThat(signIn("admin@example.test", "admin-dev-only")).startsWith("200");
    }

    /**
     * A staff member somebody has put into the group: the push fails with the status of the refusal and waits for its
     * backoff like every failed push, and the Admin's password reset is answered with an error.
     */
    @Test
    void issue229_aStaffMemberInTheProtectedGroupIsASyncError_notAnEndlessRetry() throws Exception {
        UUID id = signedUp("kc.protected", List.of(w1));
        String userId = keycloakUser("kc.protected").path("id").asString();
        assertThat(statusOf(asAdmin(), HttpMethod.PUT, "/users/" + userId + PROTECTED_GROUP, null)).isEqualTo(204);

        change(put(PATH + "/" + id + "/warehouses"), Map.of("warehouseIds", List.of(w2), "version", 1));

        assertThat(worker.processDue()).isEqualTo(1);
        assertThat(worker.processDue()).isZero();
        assertThat(member("kc.protected")).containsEntry("sync_status", "PENDING")
                .containsEntry("last_error_code", "HTTP_403").containsEntry("attempts", 1);
        action(id, "reset-password", null).andExpect(status().isServiceUnavailable());
        assertThat(signIn("kc.protected", OWN_PASSWORD)).startsWith("200");
    }

    /** The lists of users still show protected accounts, so their names and e-mail addresses stay "taken". */
    @Test
    void issue229_theNameAndTheEmailOfAProtectedAccountAreStillReportedAsTaken() throws Exception {
        var sameEmail = body("not.the.admin", List.of(w1));
        sameEmail.put("email", "admin@example.test");
        create(admin, null, sameEmail).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));

        create(admin, null, body("service-account-seller-service", List.of(w1))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USERNAME_TAKEN"));
    }

    /**
     * The export itself: only members of the group are protected, so every account with {@code ADMIN} or
     * {@code SERVICE} rights and every service account has to be one, and the group must not give anything.
     */
    @Test
    void issue229_theExportProtectsEveryPrivilegedAccountAndNoGroupCarriesARole() throws Exception {
        JsonNode realm = json.readTree(Files.readString(Path.of(REALM_FILE)));
        List<JsonNode> groups = new ArrayList<>();
        realm.path("groups").forEach(groups::add);
        for (int i = 0; i < groups.size(); i++) {
            JsonNode group = groups.get(i);
            group.path("subGroups").forEach(groups::add);
            assertThat(group.path("realmRoles")).as(group.toString()).isEmpty();
            assertThat(group.path("clientRoles")).as(group.toString()).isEmpty();
        }
        assertThat(realm.path("defaultGroups")).isEmpty();

        List<String> serviceClients = new ArrayList<>();
        for (JsonNode client : realm.path("clients")) {
            if (client.path("serviceAccountsEnabled").asBoolean()) {
                serviceClients.add(client.path("clientId").asString());
            }
        }
        List<String> listedServiceAccounts = new ArrayList<>();
        for (JsonNode user : realm.path("users")) {
            List<String> roles = strings(user.path("realmRoles"));
            boolean serviceAccount = user.has("serviceAccountClientId");
            if (serviceAccount) {
                listedServiceAccounts.add(user.path("serviceAccountClientId").asString());
            }
            if (serviceAccount || roles.contains("ADMIN") || roles.contains("SERVICE")
                    || user.path("clientRoles").has("realm-management")) {
                assertThat(strings(user.path("groups"))).as(user.path("username").asString())
                        .contains("/" + PROTECTED);
            }
        }
        // a service account that the export does not list is created by the import without any group
        assertThat(listedServiceAccounts).containsExactlyInAnyOrderElementsOf(serviceClients);
    }
}
