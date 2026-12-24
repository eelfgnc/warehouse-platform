package com.wfp.warehouse.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.staff.StaffIdentityProvider.IdentityProviderException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/**
 * UC-WAREHOUSE-015 (password reset) and UC-WAREHOUSE-016 (retry of the provisioning) through the API, with Keycloak
 * replaced. A test name starts with the use case, then criterion (ac), alternative flow (a) or error flow (e). The
 * Keycloak side is in {@link KeycloakStaffIntegrationTest}.
 */
class StaffPasswordRetryIntegrationTest extends StaffTestBase {

    private static final String RESET = "reset-password";
    private static final String RETRY = "retry-provisioning";

    @MockitoBean StaffIdentityProvider identityProvider;
    @Autowired StaffSyncWorker worker;

    @BeforeEach
    void keycloakWorks() {
        doAnswer(call -> UUID.randomUUID()).when(identityProvider).provision(any(), any());
        doNothing().when(identityProvider).resetPassword(any(), any(), anyString());
    }

    // ----- helpers -----

    private void provisionFails(String code) {
        doAnswer(call -> {
            throw new IdentityProviderException(code, "failed");
        }).when(identityProvider).provision(any(), any());
    }

    /** A member whose creation through the API failed: {@code PROVISIONING}, job {@code CREATE_PENDING}. */
    private UUID failedCreation(String username) throws Exception {
        provisionFails(IdentityProviderException.UNAVAILABLE);
        create(admin, null, body(username, List.of(w1))).andExpect(status().isServiceUnavailable());
        keycloakWorks();
        return (UUID) member(username).get("id");
    }

    /** A member with an account, inserted directly. */
    private UUID linked(String username, UUID keycloakUser, String memberStatus, String syncStatus) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO staff_member (id, keycloak_user_id, username, first_name, last_name, email, role, status,
                    created_by) VALUES (?, ?, ?, 'First', 'Last', ?, 'WAREHOUSE_WORKER', ?, ?)""")
                .params(id, keycloakUser, username, username + "@example.test", memberStatus, adminUser).update();
        jdbc.sql("""
                INSERT INTO keycloak_sync_job (staff_member_id, status, synced_revision, attempts, next_attempt_at)
                VALUES (?, ?, 1, ?, CASE WHEN ? = 'PENDING' THEN now() + interval '1 hour' END)""")
                .params(id, syncStatus, syncStatus.equals("SYNCED") ? 0 : 5, syncStatus).update();
        jdbc.sql("INSERT INTO staff_membership (staff_member_id, warehouse_id, created_by) VALUES (?, ?, ?)")
                .params(id, w1, adminUser).update();
        return id;
    }

    private ResultActions call(String token, Object id, String action, String key) throws Exception {
        var request = post(PATH + "/" + id + "/" + action);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, token);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mvc.perform(request);
    }

    private int callUnchecked(Object id, String action) {
        try {
            return call(admin, id, action, null).andReturn().getResponse().getStatus();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private interface Meanwhile {
        void run() throws Exception;
    }

    /** Runs {@code meanwhile} on another thread while the next call of Keycloak for a provisioning is running. */
    private void whileProvisioning(Meanwhile meanwhile) {
        doAnswer(invocation -> {
            doAnswer(later -> UUID.randomUUID()).when(identityProvider).provision(any(), any());
            // another thread: a nested MockMvc call would clear the security context of the running request
            CompletableFuture.runAsync(() -> {
                try {
                    meanwhile.run();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).get(30, TimeUnit.SECONDS);
            return UUID.randomUUID();
        }).when(identityProvider).provision(any(), any());
    }

    private Map<String, Object> job(UUID id) {
        return jdbc.sql("SELECT * FROM keycloak_sync_job WHERE staff_member_id = ?").param(id).query().singleRow();
    }

    private Map<String, Object> row(UUID id) {
        return jdbc.sql("SELECT * FROM staff_member WHERE id = ?").param(id).query().singleRow();
    }

    private List<String> actions(UUID id) {
        return audits(id).stream().map(event -> event.path("data").path("action").asString()).toList();
    }

    private long records(String key) {
        return jdbc.sql("SELECT count(*) FROM idempotency_record WHERE idempotency_key = ?").param(key)
                .query(Long.class).single();
    }

    private String storedResponse(String key) {
        return jdbc.sql("SELECT response_body::text FROM idempotency_record WHERE idempotency_key = ?").param(key)
                .query(String.class).single();
    }

    // ----- UC-WAREHOUSE-015 -----

    @Test
    void uc015_ac1_br3_theLinkedUserGetsANewPassword_whichIsReturnedOnceAndAudited() throws Exception {
        UUID user = UUID.randomUUID();
        UUID id = linked("jane", user, "ACTIVE", "SYNCED");
        String key = UUID.randomUUID().toString();

        JsonNode answer = read(call(admin, id, RESET, key).andExpect(status().isOk())
                .andExpect(jsonPath("$.staffMemberId").value(id.toString())));
        String password = answer.path("temporaryPassword").asString();

        assertThat(password).hasSize(TemporaryPasswords.LENGTH);
        verify(identityProvider).resetPassword(user, id, password);
        assertThat(audits(id)).singleElement().satisfies(event -> {
            JsonNode data = event.path("data");
            assertThat(data.path("action").asString()).isEqualTo("STAFF_PASSWORD_RESET");
            assertThat(data.path("actorId").asString()).isEqualTo(adminUser.toString());
            assertThat(data.path("resourceType").asString()).isEqualTo("STAFF_MEMBER");
            assertThat(data.path("warehouseId").asString()).isEqualTo(w1.toString());
            assertThat(data.path("details").isEmpty()).isTrue();
            assertThat(event.toString()).doesNotContain(password);
        });
        assertThat(storedResponse(key)).contains(id.toString()).doesNotContain(password, "temporaryPassword");
        // no local data of the member changes
        assertThat(row(id)).containsEntry("version", 0L);
        assertThat(job(id)).containsEntry("status", "SYNCED").containsEntry("desired_revision", 1L);
    }

    @Test
    void uc015_ac3_a1_aReplayHasNoPassword_andResetsNothing() throws Exception {
        UUID id = linked("jane", UUID.randomUUID(), "ACTIVE", "SYNCED");
        String key = UUID.randomUUID().toString();
        call(admin, id, RESET, key).andExpect(status().isOk());

        call(admin, id, RESET, key).andExpect(status().isOk())
                .andExpect(jsonPath("$.staffMemberId").value(id.toString()))
                .andExpect(jsonPath("$.temporaryPassword").doesNotExist());

        verify(identityProvider, times(1)).resetPassword(any(), any(), anyString());
        assertThat(actions(id)).containsExactly("STAFF_PASSWORD_RESET");
        // a new key is a new reset
        call(admin, id, RESET, UUID.randomUUID().toString()).andExpect(status().isOk())
                .andExpect(jsonPath("$.temporaryPassword").isString());
    }

    @Test
    void uc015_a2_theKeyInProgressIs409_andForAnotherMember422() throws Exception {
        UUID id = linked("jane", UUID.randomUUID(), "ACTIVE", "SYNCED");
        UUID other = linked("john", UUID.randomUUID(), "ACTIVE", "SYNCED");
        String key = UUID.randomUUID().toString();
        List<String> second = new ArrayList<>();
        doAnswer(invocation -> {
            CompletableFuture.runAsync(() -> {
                try {
                    var result = call(admin, id, RESET, key).andReturn().getResponse();
                    second.add(result.getStatus() + " " + result.getContentAsString());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).get(30, TimeUnit.SECONDS);
            return null;
        }).when(identityProvider).resetPassword(any(), any(), anyString());

        call(admin, id, RESET, key).andExpect(status().isOk());

        assertThat(second).singleElement().asString().startsWith("409").contains("IDEMPOTENCY_KEY_IN_PROGRESS");
        call(admin, other, RESET, key).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        call(admin, id, RESET, "nope").andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @ValueSource(strings = {"keycloak", "unexpected"})
    void uc015_ac4_e3_aFailureInKeycloakIs503_nothingIsStored(String failure) throws Exception {
        UUID id = linked("jane", UUID.randomUUID(), "ACTIVE", "SYNCED");
        String key = UUID.randomUUID().toString();
        doAnswer(invocation -> {
            throw failure.equals("keycloak")
                    ? new IdentityProviderException(IdentityProviderException.UNAVAILABLE, "Keycloak call failed")
                    : new IllegalStateException("echo " + invocation.getArgument(2));
        }).when(identityProvider).resetPassword(any(), any(), anyString());

        call(admin, id, RESET, key).andExpect(status().isServiceUnavailable())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("IDENTITY_PROVIDER_UNAVAILABLE"));

        assertThat(audits(id)).isEmpty();
        assertThat(records(key)).isZero();
        keycloakWorks();
        call(admin, id, RESET, key).andExpect(status().isOk()).andExpect(jsonPath("$.temporaryPassword").isString());
    }

    @Test
    void uc015_ac5_e1_e2_e2a_noResetWithoutAnAccountOrWhenInactive() throws Exception {
        UUID provisioning = failedCreation("no.account");
        UUID inactive = linked("gone", UUID.randomUUID(), "INACTIVE", "SYNCED");
        String key = UUID.randomUUID().toString();

        call(admin, provisioning, RESET, key).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        assertThat(records(key)).isZero();
        call(admin, inactive, RESET, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        call(admin, UUID.randomUUID(), RESET, null).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        call(admin, "not-a-uuid", RESET, null).andExpect(status().isBadRequest());

        verify(identityProvider, never()).resetPassword(any(), any(), anyString());
    }

    @Test
    void uc015_ac8_uc016_ac7_e4_e5_onlyAdmins() throws Exception {
        UUID id = linked("jane", UUID.randomUUID(), "ACTIVE", "SYNCED");
        for (String action : List.of(RESET, RETRY)) {
            call(null, id, action, null).andExpect(status().isUnauthorized());
            call("Bearer nonsense", id, action, null).andExpect(status().isUnauthorized());
            for (String role : List.of(Roles.WAREHOUSE_MANAGER, Roles.WAREHOUSE_WORKER, Roles.SELLER)) {
                call(bearer(UUID.randomUUID(), role), id, action, null).andExpect(status().isForbidden());
            }
        }
        verify(identityProvider, never()).resetPassword(any(), any(), anyString());
        assertThat(audits(id)).isEmpty();
    }

    // ----- UC-WAREHOUSE-016, creation pending -----

    @Test
    void uc016_ac1_aProvisioningMemberBecomesActive_withTheCurrentDataAndANewPassword() throws Exception {
        UUID id = failedCreation("late");
        // corrections after the failure (UC-WAREHOUSE-010 A3) reach Keycloak with the retry
        var corrected = Map.of("firstName", "Janet", "lastName", "Roe", "username", "later", "email",
                "later@example.test", "role", "WAREHOUSE_MANAGER", "version", 0);
        mvc.perform(put(PATH + "/" + id).header(HttpHeaders.AUTHORIZATION, admin)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(corrected)))
                .andExpect(status().isOk());

        JsonNode answer = read(call(admin, id, RETRY, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.keycloakSyncStatus").value("SYNCED"))
                .andExpect(jsonPath("$.username").value("later"))
                .andExpect(jsonPath("$.warehouseIds", contains(w1.toString())))
                .andExpect(jsonPath("$.temporaryPassword").isString()));
        String password = answer.path("temporaryPassword").asString();

        var account = ArgumentCaptor.forClass(StaffIdentityProvider.Account.class);
        verify(identityProvider, times(2)).provision(account.capture(), any());
        verify(identityProvider).provision(any(), eq(password));
        assertThat(account.getValue()).isEqualTo(new StaffIdentityProvider.Account(id, "later", "Janet", "Roe",
                "later@example.test", StaffRole.WAREHOUSE_MANAGER, List.of(w1)));
        assertThat(row(id).get("keycloak_user_id")).isNotNull();
        assertThat(row(id).get("activated_at")).isNotNull();
        assertThat(job(id)).containsEntry("status", "SYNCED").containsEntry("synced_revision", 2L)
                .containsEntry("desired_revision", 2L).containsEntry("lease_until", null)
                .containsEntry("last_error_code", null);
        assertThat(actions(id)).containsExactly("STAFF_MEMBER_UPDATED", "STAFF_ROLE_CHANGED", "STAFF_MEMBER_CREATED");
        assertThat(audits(id).toString()).doesNotContain(password);
    }

    @Test
    void uc016_ac2_a1_aReplayHasNoPassword_andProvisionsNothing() throws Exception {
        UUID id = failedCreation("again");
        String key = UUID.randomUUID().toString();
        var first = call(admin, id, RETRY, key).andExpect(status().isOk());
        JsonNode original = read(first);
        String password = original.path("temporaryPassword").asString();

        JsonNode replay = read(call(admin, id, RETRY, key).andExpect(status().isOk())
                .andExpect(jsonPath("$.temporaryPassword").doesNotExist()));

        ((tools.jackson.databind.node.ObjectNode) original).remove("temporaryPassword");
        assertThat(replay).isEqualTo(original);
        assertThat(storedResponse(key)).doesNotContain(password, "temporaryPassword");
        // the failed creation and the one retry
        verify(identityProvider, times(2)).provision(any(), any());
        assertThat(actions(id)).containsExactly("STAFF_MEMBER_CREATED");
        assertThat(job(id)).containsEntry("status", "SYNCED").containsEntry("desired_revision", 1L);
    }

    @ParameterizedTest
    @ValueSource(strings = {IdentityProviderException.UNAVAILABLE, IdentityProviderException.USERNAME_TAKEN,
            IdentityProviderException.EMAIL_TAKEN})
    void uc016_ac5_e2_e3_aFailureInKeycloakKeepsTheMemberProvisioning(String code) throws Exception {
        UUID id = failedCreation("stuck");
        provisionFails(code);
        String key = UUID.randomUUID().toString();

        call(admin, id, RETRY, key)
                .andExpect(status().is(code.equals(IdentityProviderException.UNAVAILABLE) ? 503 : 409))
                .andExpect(jsonPath("$.code").value(code));

        assertThat(row(id)).containsEntry("status", "PROVISIONING").containsEntry("keycloak_user_id", null);
        assertThat(job(id)).containsEntry("status", "CREATE_PENDING").containsEntry("attempts", 2)
                .containsEntry("last_error_code", code).containsEntry("lease_until", null);
        assertThat(audits(id)).isEmpty();
        assertThat(records(key)).isZero();
        keycloakWorks();
        call(admin, id, RETRY, key).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void uc016_e1_e4_unknownIs404_anInactiveMemberWithoutAccountIs409_untilReactivated() throws Exception {
        UUID id = failedCreation("paused");
        call(admin, id, "deactivate", null).andExpect(status().isOk());

        call(admin, id, RETRY, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        call(admin, UUID.randomUUID(), RETRY, null).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        call(admin, "not-a-uuid", RETRY, null).andExpect(status().isBadRequest());
        verify(identityProvider, times(1)).provision(any(), any());

        call(admin, id, "reactivate", null).andExpect(status().isOk());
        call(admin, id, RETRY, null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    // ----- one Keycloak writer at a time -----

    @Test
    void uc016_noRetryWhileTheCreationRuns() throws Exception {
        List<Integer> answers = new ArrayList<>();
        whileProvisioning(() -> answers.add(callUnchecked(member("busy").get("id"), RETRY)));

        create(admin, null, body("busy", List.of(w1))).andExpect(status().isCreated());

        assertThat(answers).containsExactly(409);
        verify(identityProvider, times(1)).provision(any(), any());
    }

    @Test
    void uc016_whileARetryRunsNoOtherRetry_noNewUsername_andNoDeactivation() throws Exception {
        UUID id = failedCreation("busy");
        whileProvisioning(() -> {
            call(admin, id, RETRY, null).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
            call(admin, id, "deactivate", null).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
            var renamed = Map.of("firstName", "Jane", "lastName", "Doe", "username", "renamed", "email",
                    "busy@example.test", "role", "WAREHOUSE_WORKER", "version", 0);
            mvc.perform(put(PATH + "/" + id).header(HttpHeaders.AUTHORIZATION, admin)
                    .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(renamed)))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
            // anything else is allowed and pushed afterwards
            mvc.perform(put(PATH + "/" + id + "/warehouses").header(HttpHeaders.AUTHORIZATION, admin)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("warehouseIds", List.of(w2), "version", 0))))
                    .andExpect(status().isOk());
        });

        call(admin, id, RETRY, null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.keycloakSyncStatus").value("PENDING"));

        assertThat(job(id)).containsEntry("synced_revision", 1L).containsEntry("desired_revision", 2L);
        assertThat(worker.processDue()).isEqualTo(1);
        var account = ArgumentCaptor.forClass(StaffIdentityProvider.Account.class);
        verify(identityProvider).sync(any(), account.capture(), eq(true));
        assertThat(account.getValue().warehouseIds()).containsExactly(w2);
    }

    @Test
    void uc016_theLeaseOfACrashedCreationEnds() throws Exception {
        UUID id = failedCreation("crashed");
        jdbc.sql("UPDATE keycloak_sync_job SET lease_until = now() + interval '1 minute' WHERE staff_member_id = ?")
                .param(id).update();
        call(admin, id, RETRY, null).andExpect(status().isConflict());

        jdbc.sql("UPDATE keycloak_sync_job SET lease_until = now() - interval '1 second' WHERE staff_member_id = ?")
                .param(id).update();
        call(admin, id, RETRY, null).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void uc016_aRetryThatOutlivedItsLeaseChangesNothing(boolean succeeds) throws Exception {
        UUID id = failedCreation("slow");
        doAnswer(invocation -> {
            // another instance has taken the job over
            jdbc.sql("UPDATE keycloak_sync_job SET lease_until = now() + interval '5 minutes' "
                    + "WHERE staff_member_id = ?").param(id).update();
            if (!succeeds) {
                throw new IdentityProviderException(IdentityProviderException.UNAVAILABLE, "failed");
            }
            return UUID.randomUUID();
        }).when(identityProvider).provision(any(), any());

        call(admin, id, RETRY, null).andExpect(status().is(succeeds ? 409 : 503));

        assertThat(row(id)).containsEntry("status", "PROVISIONING").containsEntry("keycloak_user_id", null);
        assertThat(job(id)).containsEntry("attempts", 1);
        assertThat(job(id).get("lease_until")).isNotNull();
        assertThat(audits(id)).isEmpty();
    }

    // ----- UC-WAREHOUSE-016, sync repair -----

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "PENDING", "SYNCED"})
    void uc016_ac4_br3_br4_aLinkedMemberIsQueuedAgain_andAudited(String syncStatus) throws Exception {
        UUID user = UUID.randomUUID();
        UUID id = linked("linked", user, "ACTIVE", syncStatus);

        call(admin, id, RETRY, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.keycloakSyncStatus").value("PENDING"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.temporaryPassword").doesNotExist());

        assertThat(job(id)).containsEntry("status", "PENDING").containsEntry("attempts", 0)
                .containsEntry("desired_revision", syncStatus.equals("SYNCED") ? 2L : 1L);
        assertThat(row(id)).containsEntry("version", 0L);
        assertThat(audits(id)).singleElement().satisfies(event -> {
            JsonNode data = event.path("data");
            assertThat(data.path("action").asString()).isEqualTo("STAFF_PROVISIONING_RETRIED");
            assertThat(data.path("actorId").asString()).isEqualTo(adminUser.toString());
            assertThat(data.path("resourceType").asString()).isEqualTo("STAFF_MEMBER");
            assertThat(data.path("details").path("previousSyncStatus").asString()).isEqualTo(syncStatus);
        });
        verify(identityProvider, never()).provision(any(), any());
        verify(identityProvider, never()).sync(any(), any(), anyBoolean());

        assertThat(worker.processDue()).isEqualTo(1);
        verify(identityProvider).sync(eq(user), any(), eq(true));
        assertThat(job(id)).containsEntry("status", "SYNCED");
    }

    @Test
    void uc016_ac4_a1_theRepairOfAnInactiveMemberKeepsItDisabled_andAReplayQueuesNothing() throws Exception {
        UUID user = UUID.randomUUID();
        UUID id = linked("off", user, "INACTIVE", "FAILED");
        String key = UUID.randomUUID().toString();
        call(admin, id, RETRY, key).andExpect(status().isOk());
        assertThat(worker.processDue()).isEqualTo(1);
        verify(identityProvider).sync(eq(user), any(), eq(false));

        call(admin, id, RETRY, key).andExpect(status().isOk())
                .andExpect(jsonPath("$.keycloakSyncStatus").value("PENDING"));

        assertThat(job(id)).containsEntry("status", "SYNCED");
        assertThat(actions(id)).containsExactly("STAFF_PROVISIONING_RETRIED");
    }
}
