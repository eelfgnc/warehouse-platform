package com.wfp.seller.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.seller.common.security.Roles;
import com.wfp.seller.support.IntegrationTestBase;
import com.wfp.seller.support.TestTokens;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * UC-SELLER-003 (list and view, "l_"/"g_"), UC-SELLER-004 (approve, "a_") and UC-SELLER-005 (reject, "r_"); names
 * cite the acceptance criterion (ac), alternative (alt) or error flow (e) of the use case.
 */
class ApplicationReviewIntegrationTest extends IntegrationTestBase {

    private static final String PATH = "/api/v1/seller-applications";

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    final UUID admin = UUID.randomUUID();
    // Keycloak adds its default roles to every token; they must not reach the audit entry
    final String adminToken = bearer(admin, Roles.ADMIN, "offline_access", "default-roles-warehouse");

    private static String bearer(UUID user, String... roles) {
        String seller = List.of(roles).contains(Roles.SELLER) ? UUID.randomUUID().toString() : null;
        return "Bearer " + TestTokens.token(user.toString(), List.of(roles), seller, null,
                "applicant-" + user + "@example.com");
    }

    private record Applicant(UUID user, String token, UUID application) {
    }

    private Applicant apply(String company) throws Exception {
        UUID user = UUID.randomUUID();
        return new Applicant(user, bearer(user), submit(bearer(user), company));
    }

    private UUID submit(String token, String company) throws Exception {
        Map<String, Object> body = Map.of("companyName", company, "contactName", "Jane Doe", "phone",
                "+905551234567", "taxNumber", "TR-1", "address",
                Map.of("line1", "Main Street 1", "line2", "Floor 2", "city", "Izmir", "postalCode", "35000",
                        "region", "Aegean", "country", "TR"));
        String response = mvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).path("id").asString());
    }

    private static MockHttpServletRequestBuilder action(String token, UUID id, String action, String body) {
        return post(PATH + "/" + id + "/" + action).header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private ResultActions approve(UUID id) throws Exception {
        return mvc.perform(action(adminToken, id, "approve", "{\"version\":0}"));
    }

    private ResultActions reject(UUID id) throws Exception {
        return mvc.perform(action(adminToken, id, "reject", "{\"reason\":\"Incomplete\",\"version\":0}"));
    }

    private ResultActions view(UUID id) throws Exception {
        return mvc.perform(get(PATH + "/" + id).header(HttpHeaders.AUTHORIZATION, adminToken));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private Map<String, Object> application(UUID id) {
        return jdbc.sql("SELECT * FROM seller_application WHERE id = ?").param(id).query().singleRow();
    }

    private List<Map<String, Object>> sellers(UUID user) {
        return jdbc.sql("SELECT * FROM seller WHERE keycloak_user_id = ?").param(user).query().listOfRows();
    }

    private List<Map<String, Object>> jobs(UUID user) {
        return jdbc.sql("SELECT * FROM keycloak_sync_job WHERE keycloak_user_id = ?").param(user).query()
                .listOfRows();
    }

    /** Stored events of an application, in publish order; the first two are those of the submit. */
    private List<JsonNode> events(UUID id) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? ORDER BY seq").param(id.toString())
                .query(String.class).list().stream().map(json::readTree).toList();
    }

    private void assertUntouched(Applicant a) {
        assertThat(application(a.application())).containsEntry("status", "PENDING").containsEntry("version", 0L)
                .containsEntry("decided_by_user_id", null).containsEntry("rejection_reason", null);
        assertThat(sellers(a.user())).isEmpty();
        assertThat(jobs(a.user())).isEmpty();
        assertThat(events(a.application())).hasSize(2);
    }

    // ---- UC-SELLER-003: list and view ----

    private static String marker() {
        return "m" + UUID.randomUUID().toString().replace("-", "");
    }

    private ResultActions list(String... params) throws Exception {
        var request = get(PATH).header(HttpHeaders.AUTHORIZATION, adminToken);
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return mvc.perform(request);
    }

    private List<String> ids(ResultActions result) throws Exception {
        List<String> ids = new ArrayList<>();
        body(result.andExpect(status().isOk())).path("content")
                .forEach(item -> ids.add(item.path("id").asString()));
        return ids;
    }

    private void submittedAt(UUID id, String instant) {
        jdbc.sql("UPDATE seller_application SET submitted_at = ?::timestamptz WHERE id = ?").params(instant, id)
                .update();
    }

    private static List<String> strings(Applicant... applicants) {
        return java.util.Arrays.stream(applicants).map(a -> a.application().toString()).toList();
    }

    @Test
    void l_ac1_statusFilter_newestFirst_statusIsRepeatable_alt1_noStatusReturnsAll() throws Exception {
        String m = marker();
        Applicant older = apply(m + " a");
        Applicant newer = apply(m + " b");
        Applicant approved = apply(m + " c");
        Applicant rejected = apply(m + " d");
        submittedAt(older.application(), "2024-01-01T00:00:00Z");
        submittedAt(newer.application(), "2024-01-02T00:00:00Z");
        submittedAt(approved.application(), "2024-01-03T00:00:00Z");
        submittedAt(rejected.application(), "2024-01-04T00:00:00Z");
        approve(approved.application()).andExpect(status().isOk());
        reject(rejected.application()).andExpect(status().isOk());

        assertThat(ids(list("q", m, "status", "PENDING"))).isEqualTo(strings(newer, older));
        assertThat(ids(list("q", m, "status", "APPROVED", "status", "REJECTED")))
                .isEqualTo(strings(rejected, approved));
        assertThat(ids(list("q", m))).isEqualTo(strings(rejected, approved, newer, older));
        assertThat(ids(list("q", m, "status", ""))).hasSize(4);
        list("status", "PENDING").andExpect(jsonPath("$.content[?(@.status != 'PENDING')]").isEmpty());
    }

    @Test
    void l_listItemHasTheFieldsOfTheUseCase_paged() throws Exception {
        String m = marker();
        Applicant a = apply(m);
        JsonNode page = body(list("q", m).andExpect(status().isOk()));
        assertThat(page.path("content").get(0).propertyNames()).containsExactlyInAnyOrder("id", "companyName",
                "contactName", "country", "applicantEmail", "status", "submittedAt");
        assertThat(page.path("page")).isEqualTo(
                json.readTree("{\"size\":20,\"number\":0,\"totalElements\":1,\"totalPages\":1}"));

        approve(a.application()).andExpect(status().isOk());
        list("q", m).andExpect(jsonPath("$.content[0].decidedAt").exists())
                .andExpect(jsonPath("$.content[0].country").value("TR"));
    }

    @Test
    void l_ac2_qMatchesNamesAndEmailBySubstringIgnoringCase_taxNumberExactly() throws Exception {
        String m = marker();
        Applicant a = apply("Acme " + m);
        jdbc.sql("UPDATE seller_application SET contact_name = ?, applicant_email = ?, tax_number = ? WHERE id = ?")
                .params("Contact-" + m, "Mail-" + m + "@example.com", "Tax-" + m, a.application()).update();

        for (String q : List.of("aCME " + m.toUpperCase(), "contact-" + m, "MAIL-" + m + "@EXAMPLE", "Tax-" + m,
                "  Tax-" + m + " ")) {
            assertThat(ids(list("q", q))).as(q).isEqualTo(strings(a));
        }
        assertThat(ids(list("q", "tax-" + m))).as("tax number is case-sensitive").isEmpty();
        assertThat(ids(list("q", "ax-" + m))).as("tax number is not a substring match").isEmpty();
    }

    @Test
    void l_qWildcardsAreLiteral() throws Exception {
        String m = marker();
        Applicant literal = apply(m + " 100%_\\ sure");
        apply(m + " 100 sure");

        assertThat(ids(list("q", m + " 100%_\\"))).isEqualTo(strings(literal));
        assertThat(ids(list("q", m + "%sure"))).isEmpty();
        assertThat(ids(list("q", m + " 10_"))).isEmpty();
        assertThat(ids(list("q", "'; DROP TABLE seller_application; --" + m))).isEmpty();
    }

    @Test
    void l_ac3_submittedFromIsInclusive_submittedToIsExclusive() throws Exception {
        String m = marker();
        Applicant first = apply(m + " a");
        Applicant second = apply(m + " b");
        submittedAt(first.application(), "2024-03-01T10:00:00Z");
        submittedAt(second.application(), "2024-03-02T10:00:00Z");

        assertThat(ids(list("q", m, "submittedFrom", "2024-03-01T10:00:00Z", "submittedTo", "2024-03-02T10:00:00Z")))
                .isEqualTo(strings(first));
        assertThat(ids(list("q", m, "submittedFrom", "2024-03-02T10:00:00.000Z"))).isEqualTo(strings(second));
        assertThat(ids(list("q", m, "submittedFrom", "2024-03-02T10:00:00.001Z"))).isEmpty();
        assertThat(ids(list("q", m, "submittedTo", "2024-03-01T13:00:00+03:00"))).isEmpty();
    }

    @Test
    void l_sortByCompanyNameOrSubmittedAt_idBreaksTies_alt2_pageAfterTheLastIsEmpty() throws Exception {
        String m = marker();
        Applicant b = apply(m + " beta");
        Applicant a = apply(m + " Alpha");
        Applicant c = apply(m + " gamma");

        assertThat(ids(list("q", m, "sort", "companyName,asc"))).isEqualTo(strings(a, b, c));
        assertThat(ids(list("q", m, "sort", "companyName,desc"))).isEqualTo(strings(c, b, a));
        assertThat(ids(list("q", m, "sort", "submittedAt,asc"))).isEqualTo(strings(b, a, c));
        jdbc.sql("UPDATE seller_application SET submitted_at = '2024-05-05T00:00:00Z' WHERE company_name LIKE ?")
                .param(m + "%").update();
        List<String> byId = strings(a, b, c).stream().sorted().toList();
        assertThat(ids(list("q", m))).isEqualTo(byId);
        assertThat(ids(list("q", m, "size", "2", "page", "1"))).containsExactly(byId.get(2));
        list("q", m, "size", "2", "page", "9").andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty()).andExpect(jsonPath("$.page.totalElements").value(3));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"status|OPEN", "status|pending", "submittedFrom|2024-01-01",
            "submittedTo|yesterday", "submittedFrom|+1000000000-01-01T00:00:00Z",
            "submittedTo|-1000000000-01-01T00:00:00Z", "page|-1", "page|21474837", "page|x", "size|0", "size|101",
            "sort|id", "sort|companyName,up"})
    void l_ac5_e2_invalidQueryParameter_returns400(String name, String value) throws Exception {
        list(name, value).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value(name));
    }

    @Test
    void l_e2_nulCharacterInQ_returns400() throws Exception {
        list("q", "a\u0000b").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("q"));
    }

    @Test
    void g_ac4_detailShowsAllData_versionAndSellerIdOnceApproved() throws Exception {
        Applicant a = apply("Mug Shop");
        JsonNode pending = body(view(a.application()).andExpect(status().isOk()));
        assertThat(pending.propertyNames()).containsExactlyInAnyOrder("id", "status", "applicantUserId",
                "applicantEmail", "companyName", "contactName", "phone", "address", "taxNumber", "submittedAt",
                "version");
        assertThat(pending.path("applicantEmail").asString()).isEqualTo("applicant-" + a.user() + "@example.com");
        assertThat(pending.path("applicantUserId").asString()).isEqualTo(a.user().toString());
        assertThat(pending.path("version").asLong()).isZero();

        String sellerId = body(approve(a.application())).path("sellerId").asString();
        view(a.application()).andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.sellerId").value(sellerId))
                .andExpect(jsonPath("$.provisioningStatus").value("PENDING"))
                .andExpect(jsonPath("$.decidedByUserId").value(admin.toString()))
                .andExpect(jsonPath("$.decidedAt").exists()).andExpect(jsonPath("$.version").value(1));
    }

    @Test
    void g_ac5_e1_unknownId_returns404_nonUuid_returns400() throws Exception {
        view(UUID.randomUUID()).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        mvc.perform(get(PATH + "/abc").header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    // ---- UC-SELLER-004: approve ----

    @Test
    void a_ac1_ac2_ac4_approve_createsOneSellerAndOnePendingJob_withoutCallingKeycloak() throws Exception {
        Applicant a = apply("Mug Shop");
        approve(a.application()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.provisioningStatus").value("PENDING"))
                .andExpect(jsonPath("$.sellerId").exists()).andExpect(jsonPath("$.version").value(1));

        assertThat(sellers(a.user())).hasSize(1);
        Map<String, Object> seller = sellers(a.user()).getFirst();
        Map<String, Object> application = application(a.application());
        for (String column : List.of("company_name", "contact_name", "phone", "address_line1", "address_line2",
                "address_city", "address_postal_code", "address_region", "address_country", "tax_number")) {
            assertThat(seller.get(column)).as(column).isNotNull().isEqualTo(application.get(column));
        }
        assertThat(seller).containsEntry("application_id", a.application()).containsEntry("created_by", admin)
                .containsEntry("provisioning_status", "PENDING").containsEntry("provisioning_synced_at", null)
                .containsEntry("version", 0L);
        assertThat(((UUID) seller.get("id")).version()).isEqualTo(7);

        // the job is still untouched: nothing was pushed to Keycloak inside the request
        assertThat(jobs(a.user())).hasSize(1);
        assertThat(jobs(a.user()).getFirst()).containsEntry("seller_id", seller.get("id"))
                .containsEntry("trigger", "APPROVAL").containsEntry("status", "PENDING")
                .containsEntry("attempt_count", 0).containsEntry("last_attempt_at", null)
                .containsEntry("created_by", admin);
        assertThat(application).containsEntry("decided_by_user_id", admin);
    }

    @Test
    void a_ac3_eventAndAuditEntryMatchTheContract() throws Exception {
        Applicant a = apply("Mug Shop");
        JsonNode response = body(approve(a.application()).andExpect(status().isOk()));
        String sellerId = response.path("sellerId").asString();

        List<JsonNode> events = events(a.application());
        assertThat(events).hasSize(4);
        JsonNode event = events.get(2);
        assertThat(event.path("type").asString()).isEqualTo("seller.SellerApplicationApproved.v1");
        assertThat(event.path("sellerid").asString()).isEqualTo(sellerId);
        assertThat(event.path("data").propertyNames()).containsExactlyInAnyOrder("applicationId", "applicantUserId",
                "sellerId", "companyName", "approvedByUserId", "approvedAt");
        assertThat(event.path("data").path("applicantUserId").asString()).isEqualTo(a.user().toString());
        assertThat(event.path("data").path("sellerId").asString()).isEqualTo(sellerId);
        assertThat(event.path("data").path("approvedByUserId").asString()).isEqualTo(admin.toString());
        assertThat(event.path("data").path("approvedAt").asString())
                .isEqualTo(response.path("decidedAt").asString());
        assertThat(jdbc.sql("SELECT topic || '|' || message_key FROM outbox_event WHERE subject = ? ORDER BY seq")
                .param(a.application().toString()).query(String.class).list().subList(2, 4)).containsExactly(
                "seller.seller-application.events|" + a.application(), "audit.events|" + a.application());

        assertThat(events.get(3).path("sellerid").asString()).isEqualTo(sellerId);
        JsonNode audit = events.get(3).path("data");
        assertThat(audit.path("action").asString()).isEqualTo("SELLER_APPLICATION_APPROVED");
        assertThat(audit.path("actorId").asString()).isEqualTo(admin.toString());
        assertThat(audit.path("actorRoles")).isEqualTo(json.readTree("[\"ADMIN\"]"));
        assertThat(audit.path("sellerId").asString()).isEqualTo(sellerId);
        assertThat(audit.path("resourceType").asString()).isEqualTo("SELLER_APPLICATION");
        assertThat(audit.path("resourceId").asString()).isEqualTo(a.application().toString());
        assertThat(audit.path("details"))
                .isEqualTo(json.valueToTree(Map.of("sellerId", sellerId, "companyName", "Mug Shop")));
    }

    @ParameterizedTest
    @CsvSource({"approve,approve", "approve,reject", "reject,approve", "reject,reject"})
    void a_ac5_r_ac5_e2_decidedApplication_returns409NotPending(String first, String second) throws Exception {
        Applicant a = apply("Shop");
        decide(first, a.application()).andExpect(status().isOk());
        var before = application(a.application());

        // also with the current version: the status is checked first
        for (int version : new int[] {0, 1}) {
            mvc.perform(action(adminToken, a.application(), second,
                            "{\"reason\":\"Again\",\"version\":" + version + "}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("APPLICATION_NOT_PENDING"));
        }
        assertThat(application(a.application())).isEqualTo(before);
        assertThat(events(a.application())).hasSize(4);
    }

    private ResultActions decide(String decision, UUID id) throws Exception {
        return decision.equals("approve") ? approve(id) : reject(id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"approve", "reject"})
    void a_ac6_r_ac5_e3_staleVersion_returns409ConcurrentModification(String decision) throws Exception {
        Applicant a = apply("Shop");
        mvc.perform(action(adminToken, a.application(), decision, "{\"reason\":\"No\",\"version\":1}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        assertUntouched(a);
    }

    /**
     * The row is locked from outside until both requests wait for it, so they really overlap. Without the row lock
     * on reading, the loser would fail on the optimistic lock with {@code CONCURRENT_MODIFICATION}.
     */
    @ParameterizedTest
    @CsvSource({"approve,approve", "approve,reject", "reject,reject"})
    void a_ac6_twoParallelDecisions_oneSucceeds_theOtherGetsNotPending(String first, String second)
            throws Exception {
        Applicant a = apply("Shop");
        List<Callable<String>> calls = new ArrayList<>();
        for (String decision : List.of(first, second)) {
            calls.add(() -> {
                var response = decide(decision, a.application()).andReturn().getResponse();
                return response.getStatus() == 200 ? "200"
                        : response.getStatus() + " " + json.readTree(response.getContentAsString()).path("code").asString();
            });
        }

        List<String> results = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(2);
             var holder = DriverManager.getConnection(jdbcUrl(), "seller_owner", "owner")) {
            holder.setAutoCommit(false);
            try (var lock = holder.prepareStatement("SELECT 1 FROM seller_application WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, a.application());
                lock.executeQuery();
            }
            List<Future<String>> futures = calls.stream().map(pool::submit).toList();
            try {
                await().atMost(Duration.ofSeconds(20)).until(() -> jdbc
                        .sql("SELECT count(*) FROM pg_locks WHERE NOT granted").query(Long.class).single() >= 2);
            } finally {
                holder.rollback();
            }
            for (var future : futures) {
                results.add(future.get());
            }
        }

        assertThat(results).containsExactlyInAnyOrder("200", "409 APPLICATION_NOT_PENDING");
        boolean approved = application(a.application()).get("status").equals("APPROVED");
        assertThat(sellers(a.user())).hasSize(approved ? 1 : 0);
        assertThat(jobs(a.user())).hasSize(approved ? 1 : 0);
        assertThat(events(a.application())).hasSize(4);
    }

    @ParameterizedTest
    @ValueSource(strings = {"approve", "reject"})
    void a_alt1_r_alt1_replayWithTheSameKey_returnsTheStoredResponse_a_e6(String decision) throws Exception {
        Applicant a = apply("Shop");
        String key = UUID.randomUUID().toString();
        String body = "{\"reason\":\"No\",\"version\":0}";
        JsonNode first = body(mvc.perform(action(adminToken, a.application(), decision, body)
                .header("Idempotency-Key", key)).andExpect(status().isOk()));
        JsonNode replay = body(mvc.perform(action(adminToken, a.application(), decision, body)
                .header("Idempotency-Key", key)).andExpect(status().isOk()));

        assertThat(replay).isEqualTo(first);
        assertThat(sellers(a.user())).hasSize(decision.equals("approve") ? 1 : 0);
        assertThat(jobs(a.user())).hasSize(decision.equals("approve") ? 1 : 0);
        assertThat(events(a.application())).hasSize(4);

        mvc.perform(action(adminToken, a.application(), decision, "{\"reason\":\"No\",\"version\":1}")
                        .header("Idempotency-Key", key)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        // the key cannot be reused for another application
        mvc.perform(action(adminToken, apply("Other").application(), decision, body).header("Idempotency-Key", key))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"approve", "reject"})
    void a_e6_r_e6_sameKeyStillRunning_returns409(String decision) throws Exception {
        Applicant a = apply("Shop");
        String key = UUID.randomUUID().toString();
        String body = "{\"reason\":\"No\",\"version\":0}";
        mvc.perform(action(adminToken, a.application(), decision, body).header("Idempotency-Key", key))
                .andExpect(status().isOk());
        jdbc.sql("""
                UPDATE idempotency_record SET status = 'IN_PROGRESS', response_status = NULL, response_body = NULL,
                       completed_at = NULL WHERE idempotency_key = ?""").param(key).update();

        mvc.perform(action(adminToken, a.application(), decision, body).header("Idempotency-Key", key))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_IN_PROGRESS"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"approve", "reject"})
    void a_e1_r_e1_unknownApplication_returns404(String decision) throws Exception {
        decide(decision, UUID.randomUUID()).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    /** action | body | status | code */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "approve|{}|422|VALIDATION_FAILED", "approve|{\"version\":null}|422|VALIDATION_FAILED",
            "approve|{\"version\":-1}|422|VALIDATION_FAILED", "approve|{\"version\":\"0\"}|400|MALFORMED_REQUEST",
            "approve|{\"version\":0.5}|400|MALFORMED_REQUEST", "approve|{|400|MALFORMED_REQUEST",
            "approve|''|400|MALFORMED_REQUEST",
            "reject|{\"reason\":\"x\"}|422|VALIDATION_FAILED",
            "reject|{\"reason\":\"x\",\"version\":-1}|422|VALIDATION_FAILED",
            "reject|{\"reason\":5,\"version\":0}|400|MALFORMED_REQUEST", "reject|{|400|MALFORMED_REQUEST"})
    void a_e4_r_e5_invalidBody(String decision, String body, int expected, String code) throws Exception {
        Applicant a = apply("Shop");
        mvc.perform(action(adminToken, a.application(), decision, body)).andExpect(status().is(expected))
                .andExpect(jsonPath("$.code").value(code));
        assertUntouched(a);
    }

    /** The applicant already has a seller, linked to an application in the given state (defence in depth). */
    @ParameterizedTest
    @ValueSource(strings = {"APPROVED", "REJECTED"})
    void a_e5_applicantAlreadyLinkedToASeller_returns409_nothingChanges(String earlier) throws Exception {
        Applicant a = apply("First");
        reject(a.application()).andExpect(status().isOk());
        jdbc.sql("UPDATE seller_application SET status = ?, rejection_reason = ? WHERE id = ?")
                .params(earlier, earlier.equals("REJECTED") ? "No" : null, a.application()).update();
        UUID second = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO seller_application (id, applicant_user_id, company_name, contact_name, phone,
                       address_line1, address_city, address_country)
                VALUES (?, ?, 'Second', 'Jane', '+12', 'Line', 'City', 'DE')""").params(second, a.user()).update();
        insertSeller(a);

        approve(second).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_A_SELLER"));

        assertThat(application(second)).containsEntry("status", "PENDING").containsEntry("version", 0L);
        assertThat(sellers(a.user())).hasSize(1);
        assertThat(jobs(a.user())).isEmpty();
        assertThat(events(second)).isEmpty();
    }

    private void insertSeller(Applicant a) {
        jdbc.sql("""
                INSERT INTO seller (id, application_id, keycloak_user_id, company_name, contact_name, phone,
                       address_line1, address_city, address_country, created_by)
                VALUES (?, ?, ?, 'First', 'Jane', '+12', 'Line', 'City', 'DE', ?)""")
                .params(UUID.randomUUID(), a.application(), a.user(), admin).update();
    }

    /** ADR-0017 B2b: whichever write of the approval fails, nothing of it remains, and a retry works. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "seller|NEW.keycloak_user_id = '%s'", "keycloak_sync_job|NEW.keycloak_user_id = '%s'",
            "outbox_event|NEW.event_type = 'seller.SellerApplicationApproved.v1' AND NEW.payload->'data'->>'applicantUserId' = '%s'",
            "outbox_event|NEW.event_type = 'audit.AuditRecorded.v1' AND NEW.payload->'data'->>'action' = 'SELLER_APPLICATION_APPROVED'"})
    void a_ac3_br2_ifAnyWriteFails_theApprovalLeavesNothing(String table, String condition) throws Exception {
        Applicant a = apply("Shop");
        String key = UUID.randomUUID().toString();
        var request = action(adminToken, a.application(), "approve", "{\"version\":0}").header("Idempotency-Key", key);
        failingInsert(table, condition.formatted(a.user()),
                () -> mvc.perform(request).andExpect(status().isInternalServerError()));
        assertUntouched(a);

        mvc.perform(request).andExpect(status().isOk());
        assertThat(sellers(a.user())).hasSize(1);
        assertThat(jobs(a.user())).hasSize(1);
    }

    private interface Call {
        void run() throws Exception;
    }

    private void failingInsert(String table, String condition, Call call) throws Exception {
        executeAsOwner("""
                CREATE FUNCTION fail_insert_for_test() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                  IF %s THEN RAISE EXCEPTION 'write failed (test)'; END IF;
                  RETURN NEW;
                END $$;
                CREATE TRIGGER fail_insert_for_test BEFORE INSERT ON %s
                  FOR EACH ROW EXECUTE FUNCTION fail_insert_for_test();
                """.formatted(condition, table));
        try {
            call.run();
        } finally {
            executeAsOwner("DROP TRIGGER fail_insert_for_test ON " + table
                    + "; DROP FUNCTION fail_insert_for_test();");
        }
    }

    // ---- UC-SELLER-005: reject ----

    @Test
    void r_ac1_ac3_reject_storesTheTrimmedReason_noSeller_theApplicantCanApplyAgain() throws Exception {
        Applicant a = apply("Shop");
        mvc.perform(action(adminToken, a.application(), "reject", "{\"reason\":\"  Incomplete \",\"version\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionReason").value("Incomplete"))
                .andExpect(jsonPath("$.decidedByUserId").value(admin.toString()))
                .andExpect(jsonPath("$.sellerId").doesNotExist())
                .andExpect(jsonPath("$.provisioningStatus").doesNotExist())
                .andExpect(jsonPath("$.version").value(1));

        assertThat(application(a.application())).containsEntry("rejection_reason", "Incomplete")
                .containsEntry("decided_by_user_id", admin);
        assertThat(sellers(a.user())).isEmpty();
        assertThat(jobs(a.user())).isEmpty(); // nothing to push: the Keycloak account stays as it is
        assertThat(submit(a.token(), "Shop again")).isNotEqualTo(a.application());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"version\":0}", "{\"reason\":null,\"version\":0}", "{\"reason\":\"\",\"version\":0}",
            "{\"reason\":\"  \\t\\n \",\"version\":0}"})
    void r_ac2_e4_missingOrBlankReason_returns422(String body) throws Exception {
        Applicant a = apply("Shop");
        mvc.perform(action(adminToken, a.application(), "reject", body)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("REJECTION_REASON_REQUIRED"));
        assertUntouched(a);
    }

    @Test
    void r_e5_reasonLimit_1000IsAccepted_longerAndNulAreNot() throws Exception {
        Applicant a = apply("Shop");
        for (String reason : List.of("a".repeat(1001), "a\u0000b")) {
            mvc.perform(action(adminToken, a.application(), "reject",
                            json.writeValueAsString(Map.of("reason", reason, "version", 0))))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors[0].field").value("reason"));
        }
        assertUntouched(a);
        mvc.perform(action(adminToken, a.application(), "reject",
                        json.writeValueAsString(Map.of("reason", "a".repeat(1000), "version", 0))))
                .andExpect(status().isOk());
    }

    @Test
    void r_ac4_eventAndAuditEntryMatchTheContract() throws Exception {
        Applicant a = apply("Shop");
        JsonNode response = body(reject(a.application()).andExpect(status().isOk()));

        List<JsonNode> events = events(a.application());
        assertThat(events).hasSize(4);
        JsonNode event = events.get(2);
        assertThat(event.path("type").asString()).isEqualTo("seller.SellerApplicationRejected.v1");
        assertThat(event.has("sellerid")).isFalse();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("applicationId", a.application().toString());
        data.put("applicantUserId", a.user().toString());
        data.put("reason", "Incomplete");
        data.put("rejectedByUserId", admin.toString());
        data.put("rejectedAt", response.path("decidedAt").asString());
        assertThat(event.path("data")).isEqualTo(json.valueToTree(data));

        assertThat(events.get(3).has("sellerid")).isFalse();
        JsonNode audit = events.get(3).path("data");
        assertThat(audit.path("action").asString()).isEqualTo("SELLER_APPLICATION_REJECTED");
        assertThat(audit.path("actorId").asString()).isEqualTo(admin.toString());
        assertThat(audit.path("actorRoles")).isEqualTo(json.readTree("[\"ADMIN\"]"));
        assertThat(audit.has("sellerId")).isFalse();
        assertThat(audit.path("resourceType").asString()).isEqualTo("SELLER_APPLICATION");
        assertThat(audit.path("resourceId").asString()).isEqualTo(a.application().toString());
        assertThat(audit.path("details")).isEqualTo(json.readTree("{\"reason\":\"Incomplete\"}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"seller.SellerApplicationRejected.v1", "audit.AuditRecorded.v1"})
    void r_ac4_ifAnOutboxWriteFails_theRejectionLeavesNothing(String eventType) throws Exception {
        Applicant a = apply("Shop");
        failingInsert("outbox_event",
                "NEW.event_type = '%s' AND NEW.subject = '%s'".formatted(eventType, a.application()),
                () -> reject(a.application()).andExpect(status().isInternalServerError()));
        assertUntouched(a);
    }

    // ---- authorization and what the applicant sees ----

    private List<MockHttpServletRequestBuilder> adminRequests(UUID id) {
        return List.of(get(PATH), get(PATH + "/" + id),
                post(PATH + "/" + id + "/approve").contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"),
                post(PATH + "/" + id + "/reject").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"No\",\"version\":0}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "offline_access", Roles.SELLER, Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER,
            Roles.SERVICE})
    void l_ac7_a_ac8_r_ac7_everyOtherRoleGets403(String role) throws Exception {
        Applicant a = apply("Shop");
        String token = role.isEmpty() ? bearer(UUID.randomUUID()) : bearer(UUID.randomUUID(), role);
        for (var request : adminRequests(a.application())) {
            mvc.perform(request.header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        // nor may the applicant decide on their own application
        for (var request : adminRequests(a.application())) {
            mvc.perform(request.header(HttpHeaders.AUTHORIZATION, a.token())).andExpect(status().isForbidden());
        }
        assertUntouched(a);
    }

    @Test
    void l_ac7_a_ac8_r_ac7_withoutToken_returns401() throws Exception {
        Applicant a = apply("Shop");
        for (var request : adminRequests(a.application())) {
            mvc.perform(request).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
        assertUntouched(a);
    }

    /** UC-SELLER-002 AC4 and BR-3, and UC-SELLER-001 E3 with the seller table of this issue. */
    @Test
    void me_approvedApplicationCarriesTheSellerId_andNothingAboutTheAdmin() throws Exception {
        Applicant a = apply("Shop");
        String sellerId = body(approve(a.application())).path("sellerId").asString();

        JsonNode me = body(mvc.perform(get(PATH + "/me").header(HttpHeaders.AUTHORIZATION, a.token()))
                .andExpect(status().isOk()));
        assertThat(me.path("sellerId").asString()).isEqualTo(sellerId);
        assertThat(me.propertyNames()).containsExactlyInAnyOrder("id", "status", "companyName", "contactName",
                "phone", "address", "taxNumber", "applicantEmail", "submittedAt", "decidedAt", "sellerId", "version");
        assertThat(me.toString()).doesNotContain(admin.toString());
    }

    @Test
    void me_rejectedApplicationHasTheReason_butNoSellerIdAndNothingAboutTheAdmin() throws Exception {
        Applicant a = apply("Shop");
        reject(a.application()).andExpect(status().isOk());

        JsonNode me = body(mvc.perform(get(PATH + "/me").header(HttpHeaders.AUTHORIZATION, a.token()))
                .andExpect(status().isOk()));
        assertThat(me.path("rejectionReason").asString()).isEqualTo("Incomplete");
        assertThat(me.has("sellerId")).isFalse();
        assertThat(me.toString()).doesNotContain(admin.toString());
    }

    @Test
    void submit_e3_linkedSellerRowAlone_returns409AlreadyASeller() throws Exception {
        Applicant a = apply("Shop");
        reject(a.application()).andExpect(status().isOk());
        insertSeller(a); // no APPROVED application and no SELLER role: only the seller row says so

        mvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, a.token()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"companyName":"A","contactName":"B","phone":"+12",
                                 "address":{"line1":"L","city":"C","country":"DE"}}"""))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_A_SELLER"));
    }
}
