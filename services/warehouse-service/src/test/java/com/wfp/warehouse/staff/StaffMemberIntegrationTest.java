package com.wfp.warehouse.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.matchesPattern;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.staff.StaffIdentityProvider.IdentityProviderException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

/**
 * UC-WAREHOUSE-010 and 011 through the API, with Keycloak replaced. A test name starts with the use case, then
 * criterion (ac) or flow (a, e). The Keycloak side is in {@link KeycloakStaffIntegrationTest}.
 */
class StaffMemberIntegrationTest extends StaffTestBase {

    @MockitoBean StaffIdentityProvider identityProvider;

    @BeforeEach
    void keycloakWorks() {
        doAnswer(call -> UUID.randomUUID()).when(identityProvider).provision(any(), any());
    }

    private void keycloakFails(String code, String reason) {
        doAnswer(call -> {
            throw new IdentityProviderException(code, reason);
        }).when(identityProvider).provision(any(), any());
    }

    private UUID created(Map<String, Object> body) throws Exception {
        return UUID.fromString(read(create(admin, null, body).andExpect(status().isCreated())).path("id").asString());
    }

    /** A member inserted directly, with the given state and warehouses. */
    private UUID insert(String username, UUID keycloakUser, String role, String memberStatus, UUID... warehouses) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO staff_member (id, keycloak_user_id, username, first_name, last_name, email, role, status,
                    created_by, created_at) VALUES (?, ?, ?, 'First', ?, ?, ?, ?, ?, ?)""")
                .params(id, keycloakUser, username, "Last-" + username, username + "@example.test", role, memberStatus,
                        adminUser, Timestamp.from(Instant.now())).update();
        jdbc.sql("INSERT INTO keycloak_sync_job (staff_member_id) VALUES (?)").param(id).update();
        for (UUID warehouse : warehouses) {
            jdbc.sql("INSERT INTO staff_membership (staff_member_id, warehouse_id, created_by) VALUES (?, ?, ?)")
                    .params(id, warehouse, adminUser).update();
        }
        return id;
    }

    private MockHttpServletResponse createUnchecked(String key, Object request) {
        try {
            return create(admin, key, request).andReturn().getResponse();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String managerOf(UUID... warehouses) {
        UUID user = UUID.randomUUID();
        insert("mgr-" + user.toString().substring(0, 8), user, "WAREHOUSE_MANAGER", "ACTIVE", warehouses);
        return bearer(user, Roles.WAREHOUSE_MANAGER);
    }

    // ----- UC-WAREHOUSE-010 -----

    @Test
    void uc010_ac1_createReturns201ActiveSyncedWithAPassword_andAuditsOnce() throws Exception {
        var request = body("Jane.Doe", List.of(w1));
        request.put("email", "Jane.Doe@Example.TEST");
        JsonNode staff = read(create(admin, null, request).andExpect(status().isCreated())
                .andExpect(header().string("Location", matchesPattern(PATH + "/[0-9a-f-]{36}")))
                .andExpect(jsonPath("$.username").value("jane.doe"))
                .andExpect(jsonPath("$.email").value("jane.doe@example.test"))
                .andExpect(jsonPath("$.role").value("WAREHOUSE_WORKER"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.keycloakSyncStatus").value("SYNCED"))
                .andExpect(jsonPath("$.warehouseIds", contains(w1.toString())))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.temporaryPassword").isString()));

        assertThat(member("jane.doe")).containsEntry("status", "ACTIVE").containsEntry("sync_status", "SYNCED")
                .containsEntry("synced_revision", 1L).containsKey("activated_at");
        assertThat(audits(staff.path("id").asString())).singleElement().satisfies(event -> {
            JsonNode data = event.path("data");
            assertThat(data.path("action").asString()).isEqualTo("STAFF_MEMBER_CREATED");
            assertThat(data.path("actorId").asString()).isEqualTo(adminUser.toString());
            assertThat(data.path("resourceType").asString()).isEqualTo("STAFF_MEMBER");
            assertThat(data.path("warehouseId").asString()).isEqualTo(w1.toString());
            assertThat(data.path("details").propertyNames()).containsExactlyInAnyOrder("username", "role",
                    "warehouseIds");
            assertThat(event.toString()).doesNotContain(staff.path("temporaryPassword").asString());
        });
    }

    @Test
    void uc010_audit_withTwoWarehousesHasNoWarehouseId() throws Exception {
        UUID id = created(body("two.houses", List.of(w1, w2)));
        assertThat(audits(id)).singleElement()
                .satisfies(event -> assertThat(event.path("data").has("warehouseId")).isFalse());
    }

    @Test
    void uc010_ac3_replayReturnsTheSameAnswerWithoutThePassword_andNoKeycloakCall() throws Exception {
        String key = UUID.randomUUID().toString();
        var request = body("replay", List.of(w1));
        var first = create(admin, key, request).andExpect(status().isCreated());
        JsonNode original = read(first);
        String location = first.andReturn().getResponse().getHeader("Location");

        JsonNode replay = read(create(admin, key, request).andExpect(status().isCreated())
                .andExpect(header().string("Location", location))
                .andExpect(jsonPath("$.temporaryPassword").doesNotExist()));
        ((tools.jackson.databind.node.ObjectNode) original).remove("temporaryPassword");
        assertThat(replay).isEqualTo(original);
        verify(identityProvider, times(1)).provision(any(), any());

        request.put("lastName", "Other");
        create(admin, key, request).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void uc010_e9_aKeyInProgressIsRefused_andAnInvalidKeyIs400() throws Exception {
        String key = UUID.randomUUID().toString();
        var request = body("busy", List.of(w1));
        List<String> second = new ArrayList<>();
        doAnswer(call -> {
            // on another thread: a nested MockMvc call would clear the security context of the running request
            var result = CompletableFuture
                    .supplyAsync(() -> createUnchecked(key, request)).get(30, TimeUnit.SECONDS);
            second.add(result.getStatus() + " " + result.getContentAsString());
            return UUID.randomUUID();
        }).when(identityProvider).provision(any(), any());

        create(admin, key, request).andExpect(status().isCreated());

        assertThat(second).singleElement().asString().startsWith("409").contains("IDEMPOTENCY_KEY_IN_PROGRESS");
        create(admin, "nope", request).andExpect(status().isBadRequest());
    }

    @Test
    void uc010_ac4_e8_keycloakDownIs503_theRecordStaysProvisioningWithoutAudit_andTheSameKeyThenGetsUsernameTaken()
            throws Exception {
        keycloakFails(IdentityProviderException.UNAVAILABLE, "Keycloak call failed: ConnectException (get a token)");
        String key = UUID.randomUUID().toString();
        var request = body("down", List.of(w1));

        create(admin, key, request).andExpect(status().isServiceUnavailable())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("IDENTITY_PROVIDER_UNAVAILABLE"));

        assertThat(member("down")).containsEntry("status", "PROVISIONING").containsEntry("keycloak_user_id", null)
                .containsEntry("sync_status", "CREATE_PENDING").containsEntry("attempts", 1)
                .containsEntry("last_error_code", "IDENTITY_PROVIDER_UNAVAILABLE")
                .containsEntry("last_error_message", "Keycloak call failed: ConnectException (get a token)");
        assertThat(audits(member("down").get("id"))).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM idempotency_record WHERE idempotency_key = ?").param(key)
                .query(Long.class).single()).isZero();
        // decision of #72: the own record holds the username, the admin uses retry-provisioning
        create(admin, key, request).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USERNAME_TAKEN"));
        verify(identityProvider, times(1)).provision(any(), any());
    }

    @Test
    void uc010_e8_anUnexpectedErrorIs503AndItsMessageIsNotStored() throws Exception {
        doAnswer(call -> {
            throw new IllegalStateException("echo " + call.getArgument(1));
        }).when(identityProvider).provision(any(), any());

        create(admin, null, body("odd", List.of(w1))).andExpect(status().isServiceUnavailable());

        assertThat(member("odd")).containsEntry("last_error_message", "IllegalStateException");
    }

    @ParameterizedTest
    @ValueSource(strings = {IdentityProviderException.USERNAME_TAKEN, IdentityProviderException.EMAIL_TAKEN})
    void uc010_e6_e7_aClashInKeycloakIs409_andTheRecordStaysProvisioning(String code) throws Exception {
        keycloakFails(code, "belongs to another account");

        create(admin, null, body("clash", List.of(w1))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(code));

        assertThat(member("clash")).containsEntry("status", "PROVISIONING").containsEntry("last_error_code", code);
    }

    @Test
    void uc010_e2_e3_usernameAndEmailAreUniqueAmongStaff_ignoringCase() throws Exception {
        created(body("first", List.of(w1)));
        var sameName = body("FIRST", List.of(w1));
        sameName.put("email", "other@example.test");
        create(admin, null, sameName).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USERNAME_TAKEN"));
        var sameMail = body("second", List.of(w1));
        sameMail.put("email", "First@Example.test");
        create(admin, null, sameMail).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
        assertThat(jdbc.sql("SELECT count(*) FROM staff_member").query(Long.class).single()).isOne();
        verify(identityProvider, times(1)).provision(any(), any());
    }

    @Test
    void uc010_br6_concurrentCreationsOfOneUsernameGiveOne201AndOne409() throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                var request = body("racer", List.of(w1));
                request.put("email", "racer" + i + "@example.test");
                results.add(pool.submit(() -> {
                    start.await();
                    return create(admin, null, request).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            assertThat(List.of(results.get(0).get(30, TimeUnit.SECONDS), results.get(1).get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
        }
    }

    @Test
    void uc010_ac7_warehouses_unknownIs404_inactiveIs422_noneIs422_nothingIsStored() throws Exception {
        UUID inactive = warehouse("OFF", false);
        create(admin, null, body("who", List.of(w1, UUID.randomUUID()))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        create(admin, null, body("who", List.of(inactive))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("WAREHOUSE_INACTIVE"));
        create(admin, null, body("who", List.of())).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("warehouseIds"));
        create(admin, null, body("who", List.of(w1, w1))).andExpect(status().isUnprocessableContent());
        assertThat(jdbc.sql("SELECT count(*) FROM staff_member").query(Long.class).single()).isZero();
        verify(identityProvider, never()).provision(any(), any());
    }

    @ParameterizedTest
    @CsvSource({
            "role, ADMIN", "role, SELLER", "username, ab", "username, has space", "username, a@b.test",
            "username, ümit", "email, not-an-address", "firstName, ' '", "lastName, ''"})
    void uc010_e1_ac7_invalidFieldsAre422(String field, String value) throws Exception {
        var request = body("valid.name", List.of(w1));
        request.put(field, value);
        create(admin, null, request).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value(field));
    }

    @Test
    void uc010_e1_lengthLimitsAndMissingFields() throws Exception {
        var request = body("a".repeat(256), List.of(w1));
        request.put("email", "a@example.test");
        request.put("firstName", "a".repeat(101));
        create(admin, null, request).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[*].field", containsInAnyOrder("firstName", "username")));
        create(admin, null, "{}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors.length()").value(6));
        create(admin, null, "{").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void uc010_e10_onlyAdminsCreate() throws Exception {
        var request = body("nobody", List.of(w1));
        create(managerOf(w1), null, request).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        create(bearer(UUID.randomUUID(), Roles.WAREHOUSE_WORKER), null, request).andExpect(status().isForbidden());
        create(bearer(UUID.randomUUID(), Roles.SELLER), null, request).andExpect(status().isForbidden());
        create(null, null, request).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    // ----- UC-WAREHOUSE-011 -----

    @Test
    void uc011_ac1_adminListsAllWithSyncStatus_filtersAndSorts() throws Exception {
        keycloakFails(IdentityProviderException.UNAVAILABLE, "down");
        create(admin, null, body("pending.p", List.of(w2))).andExpect(status().isServiceUnavailable());
        insert("bert", UUID.randomUUID(), "WAREHOUSE_WORKER", "ACTIVE", w1);
        insert("anna", UUID.randomUUID(), "WAREHOUSE_MANAGER", "ACTIVE", w1, w2);
        insert("zed_1", null, "WAREHOUSE_WORKER", "INACTIVE", w2);

        fetch(admin, "").andExpect(status().isOk()).andExpect(jsonPath("$.page.totalElements").value(4))
                .andExpect(jsonPath("$.content[0].username").value("zed_1"))
                .andExpect(jsonPath("$.content[0].keycloakSyncStatus").value("CREATE_PENDING"))
                .andExpect(jsonPath("$.content[0].version").doesNotExist())
                .andExpect(jsonPath("$.content[0].lastErrorCode").doesNotExist());
        fetch(admin, "?status=PROVISIONING").andExpect(jsonPath("$.content[*].username", contains("pending.p")));
        fetch(admin, "?status=ACTIVE&status=INACTIVE&role=WAREHOUSE_WORKER&sort=username,asc")
                .andExpect(jsonPath("$.content[*].username", contains("bert", "zed_1")));
        fetch(admin, "?warehouseId=" + w1 + "&sort=lastName,asc")
                .andExpect(jsonPath("$.content[*].username", contains("anna", "bert")))
                .andExpect(jsonPath("$.content[0].warehouseIds.length()").value(2));
        for (String q : List.of("LAST-ANNA", "anna@example", "ann")) {
            fetch(admin, "?q=" + q).andExpect(jsonPath("$.content[*].username", contains("anna")));
        }
        fetch(admin, "?q=first").andExpect(jsonPath("$.page.totalElements").value(3));
        // wildcards are ordinary characters
        fetch(admin, "?q=_").andExpect(jsonPath("$.content[*].username", contains("zed_1")));
        fetch(admin, "?q=%25").andExpect(jsonPath("$.page.totalElements").value(0));
        fetch(admin, "?size=1&page=1&sort=username").andExpect(jsonPath("$.content[*].username", contains("bert")))
                .andExpect(jsonPath("$.page.totalPages").value(4));
    }

    @Test
    void uc011_ac2_ac3_aManagerSeesOnlyMembersOfOwnWarehousesAndOnlyOverlappingIds() throws Exception {
        String manager = managerOf(w1);
        UUID both = insert("both", UUID.randomUUID(), "WAREHOUSE_WORKER", "ACTIVE", w1, w2);
        UUID other = insert("other", UUID.randomUUID(), "WAREHOUSE_WORKER", "ACTIVE", w2);
        jdbc.sql("UPDATE keycloak_sync_job SET attempts = 2, last_error_code = 'HTTP_403', last_error_message = 'x'")
                .update();

        fetch(manager, "?sort=username").andExpect(jsonPath("$.page.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].username").value("both"))
                .andExpect(jsonPath("$.content[0].warehouseIds", contains(w1.toString())));
        // A1: a warehouse outside the scope is an empty page
        fetch(manager, "?warehouseId=" + w2).andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty()).andExpect(jsonPath("$.page.totalElements").value(0));
        fetch(manager, "/" + other).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        fetch(manager, "/" + both).andExpect(status().isOk())
                .andExpect(jsonPath("$.warehouseIds", contains(w1.toString())))
                .andExpect(jsonPath("$.keycloakSyncStatus").value("CREATE_PENDING"))
                .andExpect(jsonPath("$.lastErrorCode").doesNotExist())
                .andExpect(jsonPath("$.lastErrorMessage").doesNotExist())
                .andExpect(jsonPath("$.attempts").doesNotExist());
        fetch(admin, "/" + both).andExpect(status().isOk())
                .andExpect(jsonPath("$.warehouseIds", containsInAnyOrder(w1.toString(), w2.toString())))
                .andExpect(jsonPath("$.lastErrorCode").value("HTTP_403"))
                .andExpect(jsonPath("$.lastErrorMessage").value("x"))
                .andExpect(jsonPath("$.attempts").value(2));
    }

    @Test
    void uc011_detailHasTheSyncTimesAndAuditColumns() throws Exception {
        UUID id = created(body("detail", List.of(w1)));
        fetch(managerOf(w1), "/" + id).andExpect(status().isOk())
                .andExpect(jsonPath("$.keycloakUserId").isString())
                .andExpect(jsonPath("$.activatedAt").isString())
                .andExpect(jsonPath("$.lastSyncedAt").isString())
                .andExpect(jsonPath("$.createdAt").isString())
                .andExpect(jsonPath("$.updatedAt").isString())
                .andExpect(jsonPath("$.deactivatedAt").doesNotExist())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.temporaryPassword").doesNotExist());
    }

    @Test
    void uc011_a3_anInactiveManagerHasNoScope() throws Exception {
        UUID user = UUID.randomUUID();
        UUID self = insert("gone", user, "WAREHOUSE_MANAGER", "INACTIVE", w1);
        String token = bearer(user, Roles.WAREHOUSE_MANAGER);

        fetch(token, "").andExpect(status().isOk()).andExpect(jsonPath("$.page.totalElements").value(0));
        fetch(token, "/" + self).andExpect(status().isNotFound());
        fetch(token, "/me").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INACTIVE"))
                .andExpect(jsonPath("$.warehouses").isEmpty());
    }

    @Test
    void uc011_ac4_ac5_aWorkerReadsOnlyTheOwnProfile_withCurrentWarehouses() throws Exception {
        UUID user = UUID.randomUUID();
        UUID id = insert("me.worker", user, "WAREHOUSE_WORKER", "ACTIVE", w2);
        String token = bearer(user, Roles.WAREHOUSE_WORKER);

        fetch(token, "").andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        fetch(token, "/" + id).andExpect(status().isForbidden());
        fetch(token, "/me").andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.username").value("me.worker"))
                .andExpect(jsonPath("$.warehouses.length()").value(1))
                .andExpect(jsonPath("$.warehouses[0].id").value(w2.toString()))
                .andExpect(jsonPath("$.warehouses[0].code").value("W2"))
                .andExpect(jsonPath("$.warehouses[0].name").value("W2 name"))
                .andExpect(jsonPath("$.warehouses[0].active").value(true));

        jdbc.sql("INSERT INTO staff_membership (staff_member_id, warehouse_id, created_by) VALUES (?, ?, ?)")
                .params(id, w1, adminUser).update();
        fetch(token, "/me").andExpect(jsonPath("$.warehouses[*].code", contains("W1", "W2")));
    }

    @Test
    void uc011_a2_e3_withoutRecordIs404_sellersAre403_noTokenIs401() throws Exception {
        fetch(admin, "/me").andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        fetch(bearer(UUID.randomUUID(), Roles.WAREHOUSE_WORKER), "/me").andExpect(status().isNotFound());
        for (String path : List.of("", "/me", "/" + UUID.randomUUID())) {
            fetch(bearer(UUID.randomUUID(), Roles.SELLER), path).andExpect(status().isForbidden());
            fetch(null, path).andExpect(status().isUnauthorized());
        }
        fetch(admin, "/" + UUID.randomUUID()).andExpect(status().isNotFound());
    }

    @Test
    void uc011_ac8_userIdsFindTheirMembers_andUnknownOrUnlinkedOnesAreLeftOut() throws Exception {
        UUID bert = UUID.randomUUID();
        UUID anna = UUID.randomUUID();
        insert("bert", bert, "WAREHOUSE_WORKER", "ACTIVE", w1);
        insert("anna", anna, "WAREHOUSE_MANAGER", "INACTIVE", w2);
        insert("carl", UUID.randomUUID(), "WAREHOUSE_WORKER", "ACTIVE", w1);
        insert("nobody", null, "WAREHOUSE_WORKER", "PROVISIONING", w1);
        String both = "?userId=" + bert + "&userId=" + anna;

        // repeated and unknown IDs change nothing; inactive members are found
        fetch(admin, both + "&userId=" + bert + "&userId=" + UUID.randomUUID() + "&sort=username")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(2))
                .andExpect(jsonPath("$.content[*].username", contains("anna", "bert")))
                .andExpect(jsonPath("$.content[*].keycloakUserId", contains(anna.toString(), bert.toString())));
        fetch(admin, both + "&role=WAREHOUSE_WORKER").andExpect(jsonPath("$.content[*].username", contains("bert")));
        fetch(admin, both + "&status=INACTIVE").andExpect(jsonPath("$.content[*].username", contains("anna")));
        fetch(admin, both + "&warehouseId=" + w1).andExpect(jsonPath("$.content[*].username", contains("bert")));
        fetch(admin, both + "&q=ann").andExpect(jsonPath("$.content[*].username", contains("anna")));
        fetch(admin, "?userId=" + UUID.randomUUID()).andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty());
        // the ID of the staff record is not a user ID
        fetch(admin, "?userId=" + member("bert").get("id")).andExpect(jsonPath("$.content").isEmpty());
        fetch(admin, "?q=nobody").andExpect(jsonPath("$.content[0].username").value("nobody"))
                .andExpect(jsonPath("$.content[0].keycloakUserId").doesNotExist());
        // as for the other filters, an empty value is no filter
        fetch(admin, "?userId=").andExpect(jsonPath("$.page.totalElements").value(4));
    }

    @Test
    void uc011_ac9_userIdsKeepTheRolesAndTheWarehouseScope() throws Exception {
        String manager = managerOf(w1);
        UUID own = UUID.randomUUID();
        UUID foreign = UUID.randomUUID();
        insert("own", own, "WAREHOUSE_WORKER", "ACTIVE", w1, w2);
        insert("foreign", foreign, "WAREHOUSE_WORKER", "ACTIVE", w2);

        fetch(manager, "?userId=" + own + "&userId=" + foreign).andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].keycloakUserId").value(own.toString()))
                .andExpect(jsonPath("$.content[0].warehouseIds", contains(w1.toString())));
        // out of scope looks exactly like unknown
        assertThat(read(fetch(manager, "?userId=" + foreign)))
                .isEqualTo(read(fetch(manager, "?userId=" + UUID.randomUUID())));
        fetch(bearer(own, Roles.WAREHOUSE_WORKER), "?userId=" + own).andExpect(status().isForbidden());
        fetch(bearer(UUID.randomUUID(), Roles.SELLER), "?userId=" + own).andExpect(status().isForbidden());
        fetch(null, "?userId=" + own).andExpect(status().isUnauthorized());
    }

    @Test
    void uc011_e4_atMostFiftyUserIdsPerRequest() throws Exception {
        UUID bert = UUID.randomUUID();
        insert("bert", bert, "WAREHOUSE_WORKER", "ACTIVE", w1);
        StringBuilder query = new StringBuilder("?size=50&userId=" + bert);
        for (int i = 1; i < 50; i++) {
            query.append("&userId=").append(UUID.randomUUID());
        }

        fetch(admin, query.toString()).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].username", contains("bert")));
        // repeated IDs count too
        fetch(admin, query + "&userId=" + bert).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("userId"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"?role=ADMIN", "?status=GONE", "?warehouseId=x", "?size=101", "?page=-1", "?sort=email",
            "?sort=username,up", "?q=%00", "?userId=x", "/not-a-uuid"})
    void uc011_e4_invalidParametersAre400(String query) throws Exception {
        fetch(admin, query).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }
}
