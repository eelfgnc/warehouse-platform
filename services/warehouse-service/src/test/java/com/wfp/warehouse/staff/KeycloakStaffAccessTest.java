package com.wfp.warehouse.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import com.wfp.warehouse.staff.StaffIdentityProvider.Account;
import com.wfp.warehouse.staff.StaffIdentityProvider.IdentityProviderException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/** Answers of the Admin API that a real Keycloak does not give on demand. */
class KeycloakStaffAccessTest {

    private static final UUID USER = UUID.randomUUID();
    private static final String WORKER = "[{\"id\":\"r1\",\"name\":\"WAREHOUSE_WORKER\"}]";

    private final List<String> calls = new ArrayList<>();
    private final Map<String, String> answers = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Integer> statuses = new java.util.concurrent.ConcurrentHashMap<>();
    private final Account account = new Account(UUID.randomUUID(), "jane", "Jane", "Doe", "jane@example.test",
            StaffRole.WAREHOUSE_WORKER, List.of(UUID.randomUUID()));
    private HttpServer keycloak;

    private static final String TOKEN = "POST /realms/warehouse/protocol/openid-connect/token";
    private static final String USERS = "/admin/realms/warehouse/users";
    private static final String MAPPINGS = USERS + "/" + USER + "/role-mappings/realm";

    @BeforeEach
    void start() throws IOException {
        keycloak = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        keycloak.createContext("/", exchange -> {
            String call = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
            calls.add(call);
            exchange.getRequestBody().readAllBytes();
            int status = statuses.getOrDefault(call, 200);
            if (status == 201) {
                exchange.getResponseHeaders().add("Location", url() + USERS + "/" + USER);
            }
            byte[] body = answers.getOrDefault(call, "[]").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            try (var out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        keycloak.start();
        answers.put(TOKEN, "{\"access_token\":\"t\"}");
        statuses.put("POST " + USERS, 201);
        answers.put("GET " + MAPPINGS + "/available", WORKER);
    }

    @AfterEach
    void stop() {
        keycloak.stop(0);
    }

    private String url() {
        return "http://localhost:" + keycloak.getAddress().getPort();
    }

    private static KeycloakStaffAccess access(String url) {
        return new KeycloakStaffAccess(RestClient.builder(), new KeycloakStaffProperties(url, "warehouse",
                "warehouse-provisioning", "top-secret", Duration.ofSeconds(2), Duration.ofSeconds(2)));
    }

    private void assertFails(String code, String reason) {
        assertThatThrownBy(() -> access(url()).provision(account, "one-time-value"))
                .isInstanceOfSatisfying(IdentityProviderException.class, e -> {
                    assertThat(e.code()).isEqualTo(code);
                    assertThat(e).hasMessage(reason).hasNoCause();
                });
    }

    @Test
    void theRoleComesFromTheMappableRoles_noRightToReadTheRealmIsNeeded() {
        assertThat(access(url()).provision(account, "one-time-value")).isEqualTo(USER);
        assertThat(calls).contains("POST " + MAPPINGS).noneMatch(call -> call.contains("/warehouse/roles"));
    }

    @Test
    void aRoleThatIsNotOfferedAndNotMappedIsAFailure() {
        answers.put("GET " + MAPPINGS + "/available", "[]");
        assertFails("IDENTITY_PROVIDER_UNAVAILABLE", "Keycloak does not offer the role (read the role)");
    }

    @Test
    void aRoleThatIsAlreadyMappedIsNotMappedAgain_andTheOtherStaffRoleIsRemoved() {
        answers.put("GET " + MAPPINGS, "[{\"name\":\"WAREHOUSE_WORKER\"},{\"name\":\"WAREHOUSE_MANAGER\"}]");
        access(url()).provision(account, "one-time-value");
        assertThat(calls).contains("DELETE " + MAPPINGS).doesNotContain("POST " + MAPPINGS);
    }

    @Test
    void anErrorStatusNamesTheStepOnly() {
        statuses.put("PUT " + USERS + "/" + USER + "/reset-password", 500);
        answers.put("PUT " + USERS + "/" + USER + "/reset-password", "{\"error\":\"one-time-value\"}");
        assertFails("IDENTITY_PROVIDER_UNAVAILABLE", "Keycloak answered 500 (set the password)");
    }

    @Test
    void aConflictForNeitherUsernameNorEmailIsUnavailable() {
        statuses.put("POST " + USERS, 409);
        assertFails("IDENTITY_PROVIDER_UNAVAILABLE", "Keycloak answered 409 (create the user)");
    }

    @Test
    void aWrongSecretOrAnUnreachableKeycloakIsUnavailable() throws IOException {
        statuses.put(TOKEN, 401);
        assertFails("IDENTITY_PROVIDER_UNAVAILABLE", "Keycloak answered 401 (get a token)");
        int closedPort;
        try (var socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        assertThatThrownBy(() -> access("http://localhost:" + closedPort).provision(account, "one-time-value"))
                .isInstanceOf(IdentityProviderException.class)
                .hasMessageStartingWith("Keycloak call failed: ").hasMessageEndingWith("(get a token)");
    }

    private void linkedUser() {
        answers.put("GET " + USERS + "/" + USER, "{\"id\":\"" + USER + "\",\"email\":\"old@example.test\","
                + "\"requiredActions\":[\"UPDATE_PASSWORD\"],\"attributes\":{\"staff_record_id\":[\""
                + account.staffMemberId() + "\"]}}");
    }

    private void assertSyncFails(String code, String reason) {
        assertThatThrownBy(() -> access(url()).sync(USER, account, true))
                .isInstanceOfSatisfying(IdentityProviderException.class, e -> {
                    assertThat(e.code()).isEqualTo(code);
                    assertThat(e).hasMessage(reason).hasNoCause();
                });
    }

    @Test
    void uc017_aDisabledUserIsLoggedOut_andTheEmailIsWrittenLast() {
        linkedUser();
        access(url()).sync(USER, account, false);
        String user = USERS + "/" + USER;
        assertThat(calls).containsSubsequence("GET " + user, "PUT " + user, "POST " + user + "/logout",
                "POST " + MAPPINGS, "PUT " + user);
    }

    @Test
    void uc017_anEnabledUserKeepsTheSessions() {
        linkedUser();
        access(url()).sync(USER, account, true);
        assertThat(calls).noneMatch(call -> call.endsWith("/logout"));
    }

    @Test
    void uc017_br3_aUserWithoutOurMarkerIsNotWritten() {
        answers.put("GET " + USERS + "/" + USER, "{\"id\":\"" + USER + "\"}");
        assertSyncFails("IDENTITY_PROVIDER_UNAVAILABLE",
                "The linked Keycloak user does not carry the marker of this staff member");
        assertThat(calls).noneMatch(call -> call.startsWith("PUT "));
    }

    @Test
    void uc017_e1_e3_anErrorStatusIsNamedInTheCode() {
        statuses.put("GET " + USERS + "/" + USER, 404);
        assertSyncFails("HTTP_404", "Keycloak answered 404 (read the user)");
        statuses.put("GET " + USERS + "/" + USER, 403);
        assertSyncFails("HTTP_403", "Keycloak answered 403 (read the user)");
        statuses.put("GET " + USERS + "/" + USER, 502);
        assertSyncFails("IDENTITY_PROVIDER_UNAVAILABLE", "Keycloak answered 502 (read the user)");
    }

    @Test
    void uc015_br3_br4_thePasswordIsSetBeforeTheSessionsEnd() {
        linkedUser();
        access(url()).resetPassword(USER, account.staffMemberId(), "one-time-value");
        String user = USERS + "/" + USER;
        assertThat(calls).containsExactly(TOKEN, "GET " + user, "PUT " + user + "/reset-password",
                "POST " + user + "/logout");
    }

    @Test
    void uc015_br3_aUserWithoutOurMarkerGetsNoPassword() {
        answers.put("GET " + USERS + "/" + USER, "{\"id\":\"" + USER + "\"}");
        assertThatThrownBy(() -> access(url()).resetPassword(USER, account.staffMemberId(), "one-time-value"))
                .isInstanceOf(IdentityProviderException.class)
                .hasMessage("The linked Keycloak user does not carry the marker of this staff member");
        assertThat(calls).noneMatch(call -> call.startsWith("PUT ") || call.endsWith("/logout"));
    }

    @Test
    void uc015_br4_aFailedLogoutFailsTheReset() {
        linkedUser();
        statuses.put("POST " + USERS + "/" + USER + "/logout", 500);
        assertThatThrownBy(() -> access(url()).resetPassword(USER, account.staffMemberId(), "one-time-value"))
                .isInstanceOf(IdentityProviderException.class)
                .hasMessage("Keycloak answered 500 (log out the sessions)");
    }

    @Test
    void uc016_issue81_onlyLeftOverUsersWithOurMarkerAndAnotherNameAreDeleted() {
        String marker = "\"attributes\":{\"staff_record_id\":[\"" + account.staffMemberId() + "\"]}";
        // the same answer serves the lookup by marker and by username; only "jane" is the account's name
        answers.put("GET " + USERS, "[{\"id\":\"" + USER + "\",\"username\":\"jane\"," + marker + "},"
                + "{\"id\":\"old\",\"username\":\"jnae\"," + marker + "},"
                + "{\"id\":\"foreign\",\"username\":\"other\"}]");

        access(url()).provision(account, "one-time-value");

        assertThat(calls).filteredOn(call -> call.startsWith("DELETE " + USERS + "/") && !call.contains("role"))
                .containsExactly("DELETE " + USERS + "/old");
    }

    @Test
    void secretsStayOutOfToString() {
        assertThat(new KeycloakStaffProperties("u", "r", "c", "top-secret", null, null).toString())
                .doesNotContain("top-secret");
        assertThat(new KeycloakStaffAccess.Credential("password", "one-time-value", true).toString())
                .doesNotContain("one-time-value");
    }
}
