package com.wfp.seller.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.seller.common.security.Roles;
import com.wfp.seller.support.IntegrationTestBase;
import com.wfp.seller.support.TestTokens;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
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
import tools.jackson.databind.node.ObjectNode;

/** UC-SELLER-001 (submit, "s_") and UC-SELLER-002 (own status, "v_"); names cite criterion (AC), alternative (A) or error (E). */
class SellerApplicationIntegrationTest extends IntegrationTestBase {

    private static final String PATH = "/api/v1/seller-applications";
    private static final String EMAIL = "applicant@example.com";
    private static final String BODY = """
            {"companyName":" Mug Shop ","contactName":"Jane Doe","phone":"+905551234567","taxNumber":"TR-1",
             "address":{"line1":"Main Street 1","line2":" ","city":"Izmir","postalCode":"35000","country":"TR"}}
            """;

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    UUID user;
    String token;

    @BeforeEach
    void newApplicant() {
        user = UUID.randomUUID();
        // what Keycloak puts in the token of every self-registered user
        token = token(user, List.of("default-roles-warehouse", "offline_access", "uma_authorization"));
    }

    private static String token(UUID user, List<String> roles) {
        return "Bearer " + TestTokens.token(user.toString(), roles,
                roles.contains(Roles.SELLER) ? UUID.randomUUID().toString() : null, null, EMAIL);
    }

    private static MockHttpServletRequestBuilder submit(String token, String body) {
        return post(PATH).header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private ResultActions me(String token) throws Exception {
        return mvc.perform(get(PATH + "/me").header(HttpHeaders.AUTHORIZATION, token));
    }

    private UUID submitted() throws Exception {
        String response = mvc.perform(submit(token, BODY)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).path("id").asString());
    }

    private void decide(UUID id, String status, String reason) {
        jdbc.sql("""
                        UPDATE seller_application SET status = ?, rejection_reason = ?, decided_by_user_id = ?,
                               decided_at = now(), version = version + 1 WHERE id = ?""")
                .params(status, reason, UUID.randomUUID(), id).update();
    }

    private long applications() {
        return jdbc.sql("SELECT count(*) FROM seller_application WHERE applicant_user_id = ?").param(user)
                .query(Long.class).single();
    }

    private List<JsonNode> events(UUID id) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? ORDER BY seq").param(id.toString())
                .query(String.class).list().stream().map(json::readTree).toList();
    }

    @Test
    void s_ac1_ac2_validApplication_returns201AndTakesTheEmailFromTheToken() throws Exception {
        String body = BODY.replace("{\"companyName\"",
                "{\"applicantEmail\":\"other@example.com\",\"status\":\"APPROVED\",\"id\":\"x\",\"companyName\"");
        String response = mvc.perform(submit(token, body)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.companyName").value("Mug Shop"))
                .andExpect(jsonPath("$.address.line2").doesNotExist())
                .andExpect(jsonPath("$.applicantEmail").value(EMAIL))
                .andReturn().getResponse().getContentAsString();
        String id = json.readTree(response).path("id").asString();

        Map<String, Object> row = jdbc.sql("SELECT * FROM seller_application WHERE id = ?::uuid").param(id)
                .query().singleRow();
        assertThat(row).containsEntry("applicant_user_id", user).containsEntry("applicant_email", EMAIL)
                .containsEntry("status", "PENDING").containsEntry("address_country", "TR").containsEntry("version", 0L);
    }

    @Test
    void s_ac1_locationPointsToTheApplication_a2_replayReturnsTheSameResponse() throws Exception {
        String key = UUID.randomUUID().toString();
        var first = mvc.perform(submit(token, BODY).header("Idempotency-Key", key)).andExpect(status().isCreated())
                .andReturn().getResponse();
        String id = json.readTree(first.getContentAsString()).path("id").asString();
        assertThat(first.getHeader("Location")).isEqualTo(PATH + "/" + id);

        var replay = mvc.perform(submit(token, BODY).header("Idempotency-Key", key)).andExpect(status().isCreated())
                .andReturn().getResponse();
        assertThat(json.readTree(replay.getContentAsString())).isEqualTo(json.readTree(first.getContentAsString()));
        assertThat(replay.getHeader("Location")).isEqualTo(first.getHeader("Location"));
        assertThat(applications()).isEqualTo(1);
        assertThat(events(UUID.fromString(id))).hasSize(2);

        mvc.perform(submit(token, BODY.replace("Izmir", "Ankara")).header("Idempotency-Key", key))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void s_e7_sameKeyWhileTheFirstRequestIsRunning_returns409() throws Exception {
        String key = UUID.randomUUID().toString();
        mvc.perform(submit(token, BODY).header("Idempotency-Key", key)).andExpect(status().isCreated());
        jdbc.sql("""
                UPDATE idempotency_record SET status = 'IN_PROGRESS', response_status = NULL, response_body = NULL,
                       response_location = NULL WHERE idempotency_key = ?""").param(key).update();

        mvc.perform(submit(token, BODY).header("Idempotency-Key", key)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_IN_PROGRESS"));
    }

    @Test
    void s_ac3_eventAndAuditEntryMatchTheContract() throws Exception {
        UUID id = submitted();

        assertThat(events(id)).hasSize(2);
        JsonNode event = events(id).getFirst();
        assertThat(event.path("type").asString()).isEqualTo("seller.SellerApplicationSubmitted.v1");
        assertThat(event.has("sellerid")).isFalse();
        assertThat(event.path("data").propertyNames()).containsExactlyInAnyOrder("applicationId", "applicantUserId",
                "companyName", "country", "submittedAt");
        assertThat(event.path("data").path("applicantUserId").asString()).isEqualTo(user.toString());
        assertThat(event.path("data").path("country").asString()).isEqualTo("TR");
        assertThat(jdbc.sql("SELECT topic FROM outbox_event WHERE subject = ? ORDER BY seq").param(id.toString())
                .query(String.class).list()).containsExactly("seller.seller-application.events", "audit.events");

        JsonNode audit = events(id).get(1).path("data");
        assertThat(audit.path("action").asString()).isEqualTo("SELLER_APPLICATION_SUBMITTED");
        assertThat(audit.path("actorId").asString()).isEqualTo(user.toString());
        assertThat(audit.path("actorRoles")).isEqualTo(json.readTree("[]"));
        assertThat(audit.has("sellerId")).isFalse();
        assertThat(audit.path("resourceType").asString()).isEqualTo("SELLER_APPLICATION");
        assertThat(audit.path("details")).isEqualTo(json.readTree("{\"companyName\":\"Mug Shop\",\"country\":\"TR\"}"));
    }

    @Test
    void s_ac3_ifTheAuditEntryCannotBeWritten_nothingRemains() throws Exception {
        executeAsOwner("""
                CREATE FUNCTION fail_audit_for_test() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                  IF NEW.event_type = 'audit.AuditRecorded.v1' AND NEW.payload->'data'->>'actorId' = '%s' THEN
                    RAISE EXCEPTION 'audit write failed (test)';
                  END IF;
                  RETURN NEW;
                END $$;
                CREATE TRIGGER fail_audit_for_test BEFORE INSERT ON outbox_event
                  FOR EACH ROW EXECUTE FUNCTION fail_audit_for_test();
                """.formatted(user));
        try {
            mvc.perform(submit(token, BODY)).andExpect(status().isInternalServerError());
        } finally {
            executeAsOwner("DROP TRIGGER fail_audit_for_test ON outbox_event; DROP FUNCTION fail_audit_for_test();");
        }
        assertThat(applications()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE payload->'data'->>'applicantUserId' = ?")
                .param(user.toString()).query(Long.class).single()).isZero();
    }

    @Test
    void s_ac4_secondSubmitWhilePending_returns409() throws Exception {
        submitted();
        mvc.perform(submit(token, BODY)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPLICATION_ALREADY_PENDING"));
        assertThat(applications()).isEqualTo(1);
    }

    @Test
    void s_ac4_concurrentSubmits_createExactlyOneRow() throws Exception {
        int threads = 6;
        var go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(threads)) {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return mvc.perform(submit(token, BODY)).andReturn().getResponse().getStatus();
                }));
            }
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (var result : results) {
                statuses.add(result.get());
            }
            assertThat(statuses).containsOnly(201, 409).containsOnlyOnce(201);
        }
        assertThat(applications()).isEqualTo(1);
    }

    /**
     * Another application of the same user is inserted, but not committed, before the request starts. The request
     * passes the first checks and waits at the unique index until the other transaction ends with the given status.
     */
    @ParameterizedTest
    @CsvSource({"PENDING,409,APPLICATION_ALREADY_PENDING", "APPROVED,409,ALREADY_A_SELLER", "REJECTED,201,"})
    void s_ac4_ac6_submitThatOverlapsAnotherApplication(String otherStatus, int status, String code) throws Exception {
        try (var pool = Executors.newSingleThreadExecutor();
             var other = java.sql.DriverManager.getConnection(jdbcUrl(), "seller_owner", "owner")) {
            other.setAutoCommit(false);
            try (var statement = other.createStatement()) {
                statement.execute("""
                        INSERT INTO seller_application (id, applicant_user_id, company_name, contact_name, phone,
                            address_line1, address_city, address_country)
                        VALUES (gen_random_uuid(), '%s', 'Other', 'Jane', '+905551112233', 'Street 1', 'Izmir', 'TR')
                        """.formatted(user));
                var response = pool.submit(() -> mvc.perform(submit(token, BODY)).andReturn().getResponse());
                org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(20)).until(() -> jdbc
                        .sql("SELECT count(*) FROM pg_locks WHERE NOT granted").query(Long.class).single() >= 1);
                if (!otherStatus.equals("PENDING")) {
                    statement.execute("""
                            UPDATE seller_application SET status = '%s', decided_at = now(),
                                decided_by_user_id = gen_random_uuid(), rejection_reason = %s
                            WHERE applicant_user_id = '%s'""".formatted(otherStatus,
                            otherStatus.equals("REJECTED") ? "'No'" : "NULL", user));
                }
                other.commit();
                assertThat(response.get().getStatus()).isEqualTo(status);
                assertThat(json.readTree(response.get().getContentAsString()).path("code").asString(null)).isEqualTo(code);
            }
        }
        assertThat(applications()).isEqualTo(status == 201 ? 2 : 1);
    }

    @Test
    void s_ac5_afterARejection_aNewApplicationIsAccepted() throws Exception {
        UUID first = submitted();
        decide(first, "REJECTED", "Incomplete");
        assertThat(submitted()).isNotEqualTo(first);
        assertThat(applications()).isEqualTo(2);
    }

    @Test
    void s_ac6_e3_approvedApplicantOrSellerRole_returns409() throws Exception {
        String seller = token(UUID.randomUUID(), List.of(Roles.SELLER));
        decide(submitted(), "APPROVED", null);
        for (String caller : List.of(token, seller)) {
            mvc.perform(submit(caller, BODY)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ALREADY_A_SELLER"));
        }
    }

    /** field | value (null = removed); L201 = 201 letters */
    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "null", value = {
            "companyName|null", "companyName|'  '", "companyName|L201", "contactName|null", "contactName|L201",
            "phone|null", "phone|05551234567", "phone|+0555", "phone|+1234567890123456", "phone|+90 555 123",
            "address|null", "address.line1|null", "address.line1|L201", "address.line2|L201", "address.city|null",
            "address.city|L101", "address.postalCode|L21", "address.region|L101", "address.country|null",
            "address.country|tr", "address.country|XX", "address.country|TUR", "taxNumber|L51"})
    void s_ac7_e5_everyFieldRule_returns422WithTheFieldPath(String field, String value) throws Exception {
        ObjectNode body = (ObjectNode) json.readTree(BODY);
        String[] path = field.split("\\.");
        ObjectNode parent = path.length == 2 ? (ObjectNode) body.get(path[0]) : body;
        String name = path[path.length - 1];
        if (value == null) {
            parent.remove(name);
        } else {
            parent.put(name, value.startsWith("L") ? "a".repeat(Integer.parseInt(value.substring(1))) : value);
        }
        mvc.perform(submit(token, json.writeValueAsString(body))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value(field));
        assertThat(applications()).isZero();
    }

    @Test
    void s_onlyOptionalFieldsMissing_isAccepted_a3_tokenWithoutEmail() throws Exception {
        String noEmail = "Bearer " + TestTokens.token(user.toString(), null, null, null);
        mvc.perform(submit(noEmail, """
                        {"companyName":"A","contactName":"B","phone":"+12",
                         "address":{"line1":"L","city":"C","country":"DE"}}""")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.applicantEmail").doesNotExist());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"companyName\":", "{\"companyName\":5}", "{\"address\":\"x\"}", "[]"})
    void s_e6_malformedBody_returns400(String body) throws Exception {
        mvc.perform(submit(token, body)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @ParameterizedTest
    @ValueSource(strings = {Roles.ADMIN, Roles.WAREHOUSE_WORKER, Roles.WAREHOUSE_MANAGER, Roles.SERVICE})
    void e2_otherRolesGet403_onBothEndpoints(String role) throws Exception {
        String caller = token(user, List.of(role));
        mvc.perform(submit(caller, BODY)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        me(caller).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        assertThat(applications()).isZero();
    }

    @Test
    void e1_withoutToken_returns401() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH + "/me")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void v_ac1_ac5_ac7_onlyTheOwnApplicationIsReturned() throws Exception {
        String stranger = token(UUID.randomUUID(), List.of());
        UUID id = submitted();
        me(token).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.status").value("PENDING")).andExpect(jsonPath("$.taxNumber").value("TR-1"))
                .andExpect(jsonPath("$.decidedAt").doesNotExist());
        me(stranger).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void v_ac2_ac3_rejectedShowsTheReason_aNewerApplicationWins_noDeciderId() throws Exception {
        decide(submitted(), "REJECTED", "Incomplete");
        String rejected = me(token).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionReason").value("Incomplete")).andExpect(jsonPath("$.decidedAt").exists())
                .andReturn().getResponse().getContentAsString();
        assertThat(rejected).doesNotContainIgnoringCase("decidedBy");

        UUID newer = submitted();
        me(token).andExpect(jsonPath("$.id").value(newer.toString())).andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void v_ac6_sellerCanReadTheApprovedApplication() throws Exception {
        decide(submitted(), "APPROVED", null);
        me(token(user, List.of(Roles.SELLER))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }
}
