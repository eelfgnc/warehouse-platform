package com.wfp.warehouse.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.staff.StaffIdentityProvider.IdentityProviderException;
import java.time.Duration;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/**
 * UC-WAREHOUSE-012, 013, 014 and 017 through the API and the worker, with Keycloak replaced. A test name starts with
 * the use case, then criterion (ac), alternative flow (a) or error flow (e). Moving tasks (UC-012 ac3, UC-013 ac2 and
 * ac3, UC-014 ac2) belongs to the task queue (issue #135). The Keycloak side is in
 * {@link KeycloakStaffIntegrationTest}.
 */
class StaffChangeIntegrationTest extends StaffTestBase {

    @MockitoBean StaffIdentityProvider identityProvider;
    @Autowired StaffSyncWorker worker;

    // ----- helpers -----

    /** An {@code ACTIVE} member with an account, in sync, inserted directly. */
    private UUID linked(String username, UUID keycloakUser, String role, UUID... warehouses) {
        return insert(username, keycloakUser, role, "ACTIVE", "SYNCED", warehouses);
    }

    private UUID unlinked(String username, String memberStatus) {
        return insert(username, null, "WAREHOUSE_WORKER", memberStatus, "CREATE_PENDING", w1);
    }

    private UUID insert(String username, UUID keycloakUser, String role, String memberStatus, String syncStatus,
                        UUID... warehouses) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO staff_member (id, keycloak_user_id, username, first_name, last_name, email, role, status,
                    created_by) VALUES (?, ?, ?, 'First', 'Last', ?, ?, ?, ?)""")
                .params(id, keycloakUser, username, username + "@example.test", role, memberStatus, adminUser).update();
        jdbc.sql("INSERT INTO keycloak_sync_job (staff_member_id, status, synced_revision) VALUES (?, ?, ?)")
                .params(id, syncStatus, syncStatus.equals("SYNCED") ? 1 : 0).update();
        for (UUID warehouse : warehouses) {
            jdbc.sql("INSERT INTO staff_membership (staff_member_id, warehouse_id, created_by) VALUES (?, ?, ?)")
                    .params(id, warehouse, adminUser).update();
        }
        return id;
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String token, Object body) throws Exception {
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, token);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON)
                    .content(body instanceof String text ? text : json.writeValueAsString(body));
        }
        return mvc.perform(request);
    }

    /** The unchanged body of a member made by {@link #insert}, to be modified by the test. */
    private static Map<String, Object> update(String username, long version) {
        return new java.util.LinkedHashMap<>(Map.of("firstName", "First", "lastName", "Last", "username", username,
                "email", username + "@example.test", "role", "WAREHOUSE_WORKER", "version", version));
    }

    private ResultActions change(UUID id, Object body) throws Exception {
        return send(put(PATH + "/" + id), admin, body);
    }

    private ResultActions warehouses(UUID id, List<?> warehouseIds, long version) throws Exception {
        return send(put(PATH + "/" + id + "/warehouses"), admin,
                Map.of("warehouseIds", warehouseIds, "version", version));
    }

    private ResultActions action(UUID id, String action) throws Exception {
        return send(post(PATH + "/" + id + "/" + action), admin, null);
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

    private JsonNode audit(UUID id, String action) {
        return audits(id).stream().map(event -> event.path("data"))
                .filter(data -> data.path("action").asString().equals(action)).findFirst().orElseThrow();
    }

    private void makeDue(UUID id) {
        jdbc.sql("UPDATE keycloak_sync_job SET next_attempt_at = now() - interval '1 second' "
                + "WHERE staff_member_id = ?").param(id).update();
    }

    private void keycloakFails() {
        doAnswer(call -> {
            throw new IdentityProviderException(IdentityProviderException.UNAVAILABLE, "Keycloak call failed");
        }).when(identityProvider).sync(any(), any(), anyBoolean());
    }

    private StaffIdentityProvider.Account pushed(UUID keycloakUser, boolean enabled) {
        var account = ArgumentCaptor.forClass(StaffIdentityProvider.Account.class);
        verify(identityProvider).sync(eq(keycloakUser), account.capture(), eq(enabled));
        return account.getValue();
    }

    // ----- UC-WAREHOUSE-012 -----

    @Test
    void uc012_ac1_uc017_ac7_namesAndEmailAreQueued_audited_andPushedWithoutBumpingTheVersion() throws Exception {
        UUID user = UUID.randomUUID();
        UUID id = linked("jane", user, "WAREHOUSE_WORKER", w1);
        var body = update("jane", 0);
        body.put("firstName", " Janet ");
        body.put("email", "Janet@Example.TEST");

        change(id, body).andExpect(status().isOk()).andExpect(jsonPath("$.firstName").value("Janet"))
                .andExpect(jsonPath("$.email").value("janet@example.test"))
                .andExpect(jsonPath("$.keycloakSyncStatus").value("PENDING"))
                .andExpect(jsonPath("$.version").value(1));

        assertThat(job(id)).containsEntry("desired_revision", 2L).containsEntry("status", "PENDING");
        assertThat(row(id)).containsEntry("updated_by", adminUser);
        assertThat(actions(id)).containsExactly("STAFF_MEMBER_UPDATED");
        JsonNode data = audit(id, "STAFF_MEMBER_UPDATED");
        assertThat(data.path("actorId").asString()).isEqualTo(adminUser.toString());
        assertThat(data.path("warehouseId").asString()).isEqualTo(w1.toString());
        assertThat(data.path("details").propertyNames()).containsExactlyInAnyOrder("firstName", "email");
        assertThat(data.path("details").path("email").path("old").asString()).isEqualTo("jane@example.test");
        assertThat(data.path("details").path("email").path("new").asString()).isEqualTo("janet@example.test");

        assertThat(worker.processDue()).isEqualTo(1);
        var account = pushed(user, true);
        assertThat(account.firstName()).isEqualTo("Janet");
        assertThat(account.email()).isEqualTo("janet@example.test");
        assertThat(account.warehouseIds()).containsExactly(w1);
        assertThat(job(id)).containsEntry("status", "SYNCED").containsEntry("synced_revision", 2L)
                .containsEntry("lease_until", null);
        assertThat(row(id)).containsEntry("version", 1L);
    }

    @Test
    void uc012_ac2_aRoleChangeIsAuditedOfItsOwn_andBothEntriesAreWrittenForBoth() throws Exception {
        UUID id = linked("jane", UUID.randomUUID(), "WAREHOUSE_WORKER", w1, w2);
        var body = update("jane", 0);
        body.put("role", "WAREHOUSE_MANAGER");

        change(id, body).andExpect(status().isOk()).andExpect(jsonPath("$.role").value("WAREHOUSE_MANAGER"));

        assertThat(actions(id)).containsExactly("STAFF_ROLE_CHANGED");
        JsonNode data = audit(id, "STAFF_ROLE_CHANGED");
        assertThat(data.path("details").path("previousRole").asString()).isEqualTo("WAREHOUSE_WORKER");
        assertThat(data.path("details").path("newRole").asString()).isEqualTo("WAREHOUSE_MANAGER");
        assertThat(data.has("warehouseId")).isFalse();

        body.put("role", "WAREHOUSE_WORKER");
        body.put("lastName", "Other");
        body.put("version", 1);
        change(id, body).andExpect(status().isOk());
        assertThat(actions(id)).containsExactly("STAFF_ROLE_CHANGED", "STAFF_MEMBER_UPDATED", "STAFF_ROLE_CHANGED");
    }

    @Test
    void uc012_ac4_a4_noChangeWritesNothing() throws Exception {
        UUID id = linked("jane", UUID.randomUUID(), "WAREHOUSE_WORKER", w1);
        Map<String, Object> member = row(id);
        Map<String, Object> job = job(id);
        var body = update("JANE", 0);

        change(id, body).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.keycloakSyncStatus").value("SYNCED"));

        assertThat(row(id)).isEqualTo(member);
        assertThat(job(id)).isEqualTo(job);
        assertThat(audits(id)).isEmpty();
    }

    @Test
    void uc012_ac5_a1_e4_theUsernameChangesOnlyWithoutAnAccount() throws Exception {
        UUID provisioning = unlinked("first.try", "PROVISIONING");
        var body = update("first.try", 0);
        body.put("username", "second.try");
        change(provisioning, body).andExpect(status().isOk()).andExpect(jsonPath("$.username").value("second.try"))
                .andExpect(jsonPath("$.keycloakSyncStatus").value("CREATE_PENDING"));
        assertThat(job(provisioning)).containsEntry("desired_revision", 2L);
        assertThat(worker.processDue()).isZero();

        UUID id = linked("jane", UUID.randomUUID(), "WAREHOUSE_WORKER", w1);
        var renamed = update("jane", 0);
        renamed.put("username", "john");
        change(id, renamed).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("username"));

        var taken = update("second.try", 1);
        taken.put("email", "first.try@example.test");
        taken.put("username", "jane");
        change(provisioning, taken).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USERNAME_TAKEN"));
    }

    @Test
    void uc012_ac6_ac7_e1_e2_e3_duplicatesStaleVersionAndUnknownMember() throws Exception {
        UUID id = linked("jane", UUID.randomUUID(), "WAREHOUSE_WORKER", w1);
        linked("john", UUID.randomUUID(), "WAREHOUSE_WORKER", w1);
        var body = update("jane", 0);
        body.put("email", "john@example.test");
        change(id, body).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
        change(id, update("jane", 7)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        change(UUID.randomUUID(), update("jane", 0)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        assertThat(audits(id)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"version", "firstName", "lastName", "email", "role", "username"})
    void uc012_e5_everyFieldIsRequired(String field) throws Exception {
        UUID id = linked("jane", UUID.randomUUID(), "WAREHOUSE_WORKER", w1);
        var body = update("jane", 0);
        body.remove(field);
        change(id, body).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value(field));
        change(id, "{").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void uc012_a5_anInactiveMemberCanBeEdited_andStaysDisabled() throws Exception {
        UUID user = UUID.randomUUID();
        UUID id = insert("gone", user, "WAREHOUSE_WORKER", "INACTIVE", "SYNCED", w1);
        var body = update("gone", 0);
        body.put("lastName", "Changed");
        change(id, body).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INACTIVE"));
        worker.processDue();
        assertThat(pushed(user, false).lastName()).isEqualTo("Changed");
    }

    @Test
    void uc012_ac9_uc013_ac7_uc014_onlyAdmins() throws Exception {
        UUID user = UUID.randomUUID();
        linked("mgr", user, "WAREHOUSE_MANAGER", w1);
        UUID id = linked("jane", UUID.randomUUID(), "WAREHOUSE_WORKER", w1);
        List<String> paths = List.of("", "/warehouses", "/deactivate", "/reactivate");
        for (String path : paths) {
            boolean isPut = path.isEmpty() || path.equals("/warehouses");
            Object body = path.equals("/warehouses") ? Map.of("warehouseIds", List.of(w1), "version", 0)
                    : path.isEmpty() ? update("jane", 0) : null;
            for (String token : java.util.Arrays.asList(bearer(user, Roles.WAREHOUSE_MANAGER),
                    bearer(user, Roles.WAREHOUSE_WORKER), bearer(user, Roles.SELLER), null)) {
                send(isPut ? put(PATH + "/" + id + path) : post(PATH + "/" + id + path), token, body)
                        .andExpect(token == null ? status().isUnauthorized() : status().isForbidden());
            }
        }
        assertThat(row(id)).containsEntry("version", 0L).containsEntry("status", "ACTIVE");
    }

    // ----- UC-WAREHOUSE-013 -----

    @Test
    void uc013_ac1_replacingTheSetCountsAtOnce_isQueuedAndAudited() throws Exception {
        UUID user = UUID.randomUUID();
        UUID id = linked("mgr", user, "WAREHOUSE_MANAGER", w1);
        String token = bearer(user, Roles.WAREHOUSE_MANAGER);
        send(get("/api/v1/warehouses/" + w1), token, null).andExpect(status().isOk());

        warehouses(id, List.of(w2), 0).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.warehouseIds[0]").value(w2.toString()))
                .andExpect(jsonPath("$.warehouseIds.length()").value(1));

        send(get("/api/v1/warehouses/" + w1), token, null).andExpect(status().isNotFound());
        send(get("/api/v1/warehouses/" + w2), token, null).andExpect(status().isOk());
        assertThat(job(id)).containsEntry("desired_revision", 2L).containsEntry("status", "PENDING");
        JsonNode data = audit(id, "STAFF_MEMBERSHIP_CHANGED");
        assertThat(data.path("details").path("previousWarehouseIds").get(0).asString()).isEqualTo(w1.toString());
        assertThat(data.path("details").path("newWarehouseIds").get(0).asString()).isEqualTo(w2.toString());
        assertThat(data.path("warehouseId").asString()).isEqualTo(w2.toString());

        worker.processDue();
        assertThat(pushed(user, true).warehouseIds()).containsExactly(w2);
    }

    @Test
    void uc013_ac4_ac5_e3_e4_onlyAddedWarehousesAreChecked() throws Exception {
        UUID closed = warehouse("W3", false);
        UUID id = linked("jane", UUID.randomUUID(), "WAREHOUSE_WORKER", w1, closed);

        warehouses(id, List.of(w1, w2, closed), 0).andExpect(status().isOk());

        warehouses(id, List.of(w1), 1).andExpect(status().isOk());
        warehouses(id, List.of(w1, closed), 2).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("WAREHOUSE_INACTIVE"));
        warehouses(id, List.of(UUID.randomUUID()), 2).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        warehouses(id, List.of(), 2).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        warehouses(id, List.of(w2, w2), 2).andExpect(status().isUnprocessableContent());
        warehouses(id, List.of("nope"), 2).andExpect(status().isBadRequest());
        warehouses(id, List.of(w2), 0).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        warehouses(UUID.randomUUID(), List.of(w2), 0).andExpect(status().isNotFound());
        send(put(PATH + "/" + id + "/warehouses"), admin, Map.of("warehouseIds", List.of(w2)))
                .andExpect(status().isUnprocessableContent());
        assertThat(row(id)).containsEntry("version", 2L);
    }

    @Test
    void uc013_ac6_a1_theCurrentSetWritesNothing() throws Exception {
        UUID id = linked("jane", UUID.randomUUID(), "WAREHOUSE_WORKER", w1, w2);
        Map<String, Object> job = job(id);

        warehouses(id, List.of(w2, w1), 0).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(0));

        assertThat(job(id)).isEqualTo(job);
        assertThat(audits(id)).isEmpty();
    }

    // ----- UC-WAREHOUSE-014 -----

    @Test
    void uc014_ac1_ac4_deactivateAndReactivateAreQueuedAuditedAndPushed() throws Exception {
        UUID user = UUID.randomUUID();
        UUID id = linked("jane", user, "WAREHOUSE_WORKER", w1);

        action(id, "deactivate").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INACTIVE"))
                .andExpect(jsonPath("$.deactivatedAt").exists()).andExpect(jsonPath("$.version").value(1));
        assertThat(row(id)).containsEntry("deactivated_by", adminUser);
        worker.processDue();
        pushed(user, false);

        action(id, "reactivate").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.deactivatedAt").doesNotExist())
                .andExpect(jsonPath("$.warehouseIds[0]").value(w1.toString()));
        worker.processDue();
        pushed(user, true);

        assertThat(actions(id)).containsExactly("STAFF_MEMBER_DEACTIVATED", "STAFF_MEMBER_REACTIVATED");
        assertThat(audit(id, "STAFF_MEMBER_DEACTIVATED").path("resourceType").asString()).isEqualTo("STAFF_MEMBER");
        assertThat(job(id)).containsEntry("status", "SYNCED").containsEntry("synced_revision", 3L);
    }

    @Test
    void uc014_deactivationDoesNotWaitForTheBackoffOfAnEarlierFailure() throws Exception {
        UUID id = linked("jane", UUID.randomUUID(), "WAREHOUSE_WORKER", w1);
        jdbc.sql("UPDATE keycloak_sync_job SET status = 'PENDING', desired_revision = 2, attempts = 9, "
                + "next_attempt_at = now() + interval '15 minutes' WHERE staff_member_id = ?").param(id).update();

        action(id, "deactivate").andExpect(status().isOk());

        assertThat(job(id)).containsEntry("attempts", 0);
        assertThat(worker.processDue()).isEqualTo(1);
    }

    @Test
    void uc014_ac3_ac5_a1_withoutAnAccountThereIsNothingToPush() throws Exception {
        UUID id = unlinked("new.one", "PROVISIONING");

        action(id, "deactivate").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INACTIVE"))
                .andExpect(jsonPath("$.keycloakSyncStatus").value("CREATE_PENDING"));
        assertThat(worker.processDue()).isZero();
        action(id, "reactivate").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PROVISIONING"));

        assertThat(worker.processDue()).isZero();
        verifyNoInteractions(identityProvider);
    }

    @Test
    void uc014_ac6_ac8_e1_e2_wrongStatesVersionsAndReplays() throws Exception {
        UUID id = linked("jane", UUID.randomUUID(), "WAREHOUSE_WORKER", w1);
        UUID provisioning = unlinked("new.one", "PROVISIONING");
        for (UUID wrong : List.of(id, provisioning)) {
            action(wrong, "reactivate").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        }
        send(post(PATH + "/" + id + "/deactivate"), admin, Map.of("version", 5)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        String key = UUID.randomUUID().toString();
        for (int i = 0; i < 2; i++) {
            send(post(PATH + "/" + id + "/deactivate").header("Idempotency-Key", key), admin, Map.of("version", 0))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        }
        action(id, "deactivate").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        action(UUID.randomUUID(), "deactivate").andExpect(status().isNotFound());
        action(UUID.randomUUID(), "reactivate").andExpect(status().isNotFound());
        send(post(PATH + "/not-a-uuid/deactivate"), admin, null).andExpect(status().isBadRequest());
        assertThat(actions(id)).containsExactly("STAFF_MEMBER_DEACTIVATED");
    }

    @Test
    void uc014_ac7_br5_aStillValidTokenHasNoScopeAfterDeactivation() throws Exception {
        UUID user = UUID.randomUUID();
        UUID id = linked("mgr", user, "WAREHOUSE_MANAGER", w1);
        String token = bearer(user, Roles.WAREHOUSE_MANAGER);
        var location = Map.of("warehouseId", w1, "code", "A-1", "type", "STORAGE");
        String locationId = read(send(post("/api/v1/locations"), token, location).andExpect(status().isCreated()))
                .path("id").asString();

        action(id, "deactivate").andExpect(status().isOk());

        for (String list : List.of("/api/v1/warehouses", "/api/v1/locations", PATH)) {
            send(get(list), token, null).andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty());
        }
        send(get("/api/v1/locations/" + locationId), token, null).andExpect(status().isNotFound());
        send(get(PATH + "/" + id), token, null).andExpect(status().isNotFound());
        var rename = Map.of("code", "A-2", "type", "STORAGE", "version", 0);
        send(post("/api/v1/locations"), token, location).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        send(put("/api/v1/locations/" + locationId), token, rename).andExpect(status().isForbidden());
        send(post("/api/v1/locations/" + locationId + "/deactivate"), token, null).andExpect(status().isForbidden());
        send(post("/api/v1/locations/" + locationId + "/reactivate"), token, null).andExpect(status().isForbidden());
    }

    // ----- UC-WAREHOUSE-017 -----

    @Test
    void uc017_ac4_a1_aChangeDuringAPushIsPushedNext() throws Exception {
        UUID user = UUID.randomUUID();
        UUID id = linked("jane", user, "WAREHOUSE_WORKER", w1);
        warehouses(id, List.of(w2), 0).andExpect(status().isOk());
        warehouses(id, List.of(w1, w2), 1).andExpect(status().isOk());
        var pushes = new java.util.ArrayList<Boolean>();
        doAnswer(call -> {
            if (pushes.isEmpty()) {
                action(id, "deactivate").andExpect(status().isOk());
                // the running lease is not taken away, so nobody else picks the job up meanwhile
                assertThat(worker.processDue()).isZero();
            }
            pushes.add(call.getArgument(2));
            return null;
        }).when(identityProvider).sync(any(), any(), anyBoolean());

        assertThat(worker.processDue()).isEqualTo(2);

        assertThat(pushes).containsExactly(true, false);
        assertThat(job(id)).containsEntry("status", "SYNCED").containsEntry("synced_revision", 4L);
    }

    @Test
    void uc017_ac5_e1_e2_failuresBackOff_theTenthEndsFailedAndAudited_aNewChangeStartsAgain() throws Exception {
        UUID id = linked("jane", UUID.randomUUID(), "WAREHOUSE_WORKER", w1);
        warehouses(id, List.of(w2), 0).andExpect(status().isOk());
        keycloakFails();

        for (int attempt = 1; attempt <= 10; attempt++) {
            assertThat(worker.processDue()).isEqualTo(1);
            Map<String, Object> job = job(id);
            assertThat(job).containsEntry("attempts", attempt).containsEntry("lease_until", null)
                    .containsEntry("last_error_code", "IDENTITY_PROVIDER_UNAVAILABLE")
                    .containsEntry("status", attempt < 10 ? "PENDING" : "FAILED");
            if (attempt < 10) {
                long expected = Math.min(10L << (attempt - 1), 900);
                assertThat(Duration.between(((Timestamp) job.get("last_attempt_at")).toInstant(),
                        ((Timestamp) job.get("next_attempt_at")).toInstant())).hasSeconds(expected);
                assertThat(worker.processDue()).as("not before the backoff ends").isZero();
                makeDue(id);
            }
        }
        makeDue(id);
        assertThat(worker.processDue()).isZero();
        verify(identityProvider, times(10)).sync(any(), any(), anyBoolean());

        assertThat(actions(id)).containsExactly("STAFF_MEMBERSHIP_CHANGED", "STAFF_KEYCLOAK_SYNC_FAILED");
        JsonNode data = audit(id, "STAFF_KEYCLOAK_SYNC_FAILED");
        assertThat(data.path("actorId").asString()).isEqualTo("system:warehouse-service");
        assertThat(data.path("actorRoles").get(0).asString()).isEqualTo("SYSTEM");
        assertThat(data.path("actorRoles").size()).isEqualTo(1);
        assertThat(data.path("details").path("attempts").asInt()).isEqualTo(10);
        assertThat(data.path("details").path("lastErrorCode").asString()).isEqualTo("IDENTITY_PROVIDER_UNAVAILABLE");
        send(get(PATH + "/" + id), admin, null).andExpect(jsonPath("$.keycloakSyncStatus").value("FAILED"));

        warehouses(id, List.of(w1), 1).andExpect(status().isOk())
                .andExpect(jsonPath("$.keycloakSyncStatus").value("PENDING"))
                .andExpect(jsonPath("$.attempts").value(0));
    }

    @Test
    void uc017_a3_aChangeDuringTheLastAttemptIsNotGivenUpWithIt() throws Exception {
        UUID id = linked("jane", UUID.randomUUID(), "WAREHOUSE_WORKER", w1);
        warehouses(id, List.of(w2), 0).andExpect(status().isOk());
        jdbc.sql("UPDATE keycloak_sync_job SET attempts = 9 WHERE staff_member_id = ?").param(id).update();
        doAnswer(call -> {
            warehouses(id, List.of(w1), 1).andExpect(status().isOk());
            throw new IdentityProviderException(IdentityProviderException.UNAVAILABLE, "down");
        }).doAnswer(call -> null).when(identityProvider).sync(any(), any(), anyBoolean());

        assertThat(worker.processDue()).isEqualTo(2);

        assertThat(job(id)).containsEntry("status", "SYNCED");
        assertThat(actions(id)).doesNotContain("STAFF_KEYCLOAK_SYNC_FAILED");
    }

    @Test
    void uc017_ac6_twoInstancesDoNotPushTheSameJob() throws Exception {
        UUID id = linked("jane", UUID.randomUUID(), "WAREHOUSE_WORKER", w1);
        warehouses(id, List.of(w2), 0).andExpect(status().isOk());
        var running = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        doAnswer(call -> {
            running.countDown();
            assertThat(finish.await(20, TimeUnit.SECONDS)).isTrue();
            return null;
        }).when(identityProvider).sync(any(), any(), anyBoolean());

        var first = CompletableFuture.supplyAsync(worker::processDue);
        assertThat(running.await(20, TimeUnit.SECONDS)).isTrue();
        assertThat(worker.processDue()).isZero();
        finish.countDown();

        assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(1);
        verify(identityProvider).sync(any(), any(), anyBoolean());
    }

    @Test
    void uc017_aPushThatOutlivedItsLeaseIsRepeated() throws Exception {
        UUID id = linked("jane", UUID.randomUUID(), "WAREHOUSE_WORKER", w1);
        warehouses(id, List.of(w2), 0).andExpect(status().isOk());
        var pushes = new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(call -> {
            if (pushes.incrementAndGet() == 1) {
                // the lease ends while the first push hangs, and another instance does the whole job
                jdbc.sql("UPDATE keycloak_sync_job SET lease_until = now() - interval '1 second' "
                        + "WHERE staff_member_id = ?").param(id).update();
                assertThat(worker.processDue()).isEqualTo(1);
                assertThat(job(id)).containsEntry("status", "SYNCED");
            }
            return null;
        }).when(identityProvider).sync(any(), any(), anyBoolean());

        worker.processDue();

        // the first push may have landed after the second one, so the current state goes out once more
        assertThat(pushes).hasValue(3);
        assertThat(job(id)).containsEntry("status", "SYNCED");
    }

    @Test
    void uc017_a2_aLeaseOfACrashedInstanceEnds() throws Exception {
        UUID id = linked("jane", UUID.randomUUID(), "WAREHOUSE_WORKER", w1);
        warehouses(id, List.of(w2), 0).andExpect(status().isOk());
        jdbc.sql("UPDATE keycloak_sync_job SET lease_until = ? WHERE staff_member_id = ?")
                .params(Timestamp.from(Instant.now().plusSeconds(60)), id).update();
        assertThat(worker.processDue()).isZero();
        jdbc.sql("UPDATE keycloak_sync_job SET lease_until = ? WHERE staff_member_id = ?")
                .params(Timestamp.from(Instant.now().minusSeconds(1)), id).update();
        assertThat(worker.processDue()).isEqualTo(1);
    }

    // ----- changes while the account is being created -----

    private JsonNode createWhileKeycloakRuns(String username, ThrowingChange meanwhile) throws Exception {
        doAnswer(call -> {
            StaffIdentityProvider.Account account = call.getArgument(0);
            // on another thread: a nested MockMvc request would clear the security context of the creation
            CompletableFuture.runAsync(() -> {
                try {
                    meanwhile.run(account.staffMemberId());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).get(30, TimeUnit.SECONDS);
            return UUID.randomUUID();
        }).when(identityProvider).provision(any(), any());
        return read(create(admin, null, body(username, List.of(w1))).andExpect(status().isCreated()));
    }

    private interface ThrowingChange {
        void run(UUID staffMemberId) throws Exception;
    }

    @Test
    void uc014_aDeactivationDuringTheCreationDisablesTheNewAccount() throws Exception {
        JsonNode created = createWhileKeycloakRuns("too.late", id -> action(id, "deactivate")
                .andExpect(status().isOk()));
        UUID id = UUID.fromString(created.path("id").asString());

        assertThat(created.path("status").asString()).isEqualTo("INACTIVE");
        assertThat(created.path("keycloakSyncStatus").asString()).isEqualTo("PENDING");
        assertThat(row(id).get("keycloak_user_id")).isNotNull();
        verify(identityProvider, never()).sync(any(), any(), anyBoolean());

        assertThat(worker.processDue()).isEqualTo(1);
        pushed((UUID) row(id).get("keycloak_user_id"), false);
        assertThat(job(id)).containsEntry("status", "SYNCED");
    }

    @Test
    void uc012_uc013_changesDuringTheCreationArePushedAfterwards_theUsernameIsKept() throws Exception {
        JsonNode created = createWhileKeycloakRuns("in.flight", id -> {
            var renamed = update("in.flight", 0);
            renamed.put("username", "other.name");
            change(id, renamed).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
            var body = update("in.flight", 0);
            body.put("role", "WAREHOUSE_MANAGER");
            change(id, body).andExpect(status().isOk());
            warehouses(id, List.of(w2), 1).andExpect(status().isOk());
        });
        UUID id = UUID.fromString(created.path("id").asString());
        assertThat(created.path("status").asString()).isEqualTo("ACTIVE");
        assertThat(created.path("keycloakSyncStatus").asString()).isEqualTo("PENDING");

        assertThat(worker.processDue()).isEqualTo(1);
        var account = pushed((UUID) row(id).get("keycloak_user_id"), true);
        assertThat(account.role()).isEqualTo(StaffRole.WAREHOUSE_MANAGER);
        assertThat(account.warehouseIds()).containsExactly(w2);
        assertThat(job(id)).containsEntry("status", "SYNCED");
    }

    @Test
    void uc012_a1_afterAFailedCreationTheUsernameCanBeCorrected() throws Exception {
        doAnswer(call -> {
            throw new IdentityProviderException(IdentityProviderException.USERNAME_TAKEN, "taken");
        }).when(identityProvider).provision(any(), any());
        create(admin, null, body("taken.name", List.of(w1))).andExpect(status().isConflict());
        UUID id = (UUID) member("taken.name").get("id");
        var body = new java.util.LinkedHashMap<>(body("free.name", List.of()));
        body.remove("warehouseIds");
        body.put("version", 0);

        change(id, body).andExpect(status().isOk()).andExpect(jsonPath("$.username").value("free.name"));
    }
}
