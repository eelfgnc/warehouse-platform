package com.wfp.warehouse.warehouse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.support.IntegrationTestBase;
import com.wfp.warehouse.support.TestTokens;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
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

/** UC-WAREHOUSE-001 to 005. A test name starts with the last digits of the use case, then criterion (ac) or flow (a, e). */
class WarehouseIntegrationTest extends IntegrationTestBase {

    private static final String PATH = "/api/v1/warehouses";
    private static final UUID ADMIN_ID = UUID.randomUUID();
    private static final String ADMIN = token(ADMIN_ID, Roles.ADMIN);

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    @BeforeEach
    void noWarehouses() {
        jdbc.sql("DELETE FROM staff_membership").update();
        jdbc.sql("DELETE FROM staff_member").update();
        jdbc.sql("DELETE FROM location").update();
        jdbc.sql("DELETE FROM warehouse").update();
    }

    private static String token(UUID user, String role) {
        return "Bearer " + TestTokens.token(user.toString(), List.of(role),
                role.equals(Roles.SELLER) ? UUID.randomUUID().toString() : null, null);
    }

    private static String body(String code) {
        return """
                {"code":"%s","name":"Main","timeZone":"Europe/Istanbul",
                 "address":{"line1":"Dock 1","city":"Istanbul","country":"TR"}}""".formatted(code);
    }

    private static String update(String name, long version) {
        return """
                {"name":"%s","timeZone":"Europe/Istanbul","dayStartTime":"06:00","version":%d,"code":"OTHER",
                 "active":false,"address":{"line1":"Dock 1","city":"Istanbul","country":"TR"}}""".formatted(name, version);
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String token, String content) throws Exception {
        request.header(HttpHeaders.AUTHORIZATION, token);
        return mvc.perform(content == null ? request : request.contentType(MediaType.APPLICATION_JSON).content(content));
    }

    private ResultActions createRequest(String content) throws Exception {
        return send(post(PATH), ADMIN, content);
    }

    private UUID create(String code) throws Exception {
        String response = createRequest(body(code)).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString();
        return UUID.fromString(json.readTree(response).path("id").asString());
    }

    private ResultActions action(UUID id, String action, String content) throws Exception {
        return send(post(PATH + "/" + id + "/" + action), ADMIN, content);
    }

    private List<JsonNode> events(UUID id, String type) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? AND event_type = ? ORDER BY seq")
                .params(id.toString(), type).query(String.class).list().stream()
                .map(p -> json.readTree(p).path("data")).toList();
    }

    private List<String> auditActions(UUID id) {
        return events(id, "audit.AuditRecorded.v1").stream().map(d -> d.path("action").asString()).toList();
    }

    private long outboxRows(UUID id) {
        return jdbc.sql("SELECT count(*) FROM outbox_event WHERE subject = ?").param(id.toString())
                .query(Long.class).single();
    }

    private long defaults() {
        return jdbc.sql("SELECT count(*) FROM warehouse WHERE default_for_inbound").query(Long.class).single();
    }

    private UUID staffMember(String role, String status, UUID... warehouses) {
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO staff_member (id, keycloak_user_id, username, first_name, last_name, email, role, status, created_by)
                VALUES (?, ?, ?, 'A', 'B', ?, ?, ?, ?)""")
                .params(user, user, "u-" + user, user + "@example.com", role, status, ADMIN_ID).update();
        for (UUID warehouse : warehouses) {
            jdbc.sql("INSERT INTO staff_membership (staff_member_id, warehouse_id, created_by) VALUES (?, ?, ?)")
                    .params(user, warehouse, ADMIN_ID).update();
        }
        return user;
    }

    private static <T> List<T> inParallel(List<Callable<T>> calls) throws Exception {
        var go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(calls.size())) {
            List<Future<T>> results = new ArrayList<>();
            for (var call : calls) {
                results.add(pool.submit(() -> {
                    go.await();
                    return call.call();
                }));
            }
            go.countDown();
            List<T> values = new ArrayList<>();
            for (var result : results) {
                values.add(result.get());
            }
            return values;
        }
    }

    // --- 001 create

    @Test
    void uc001_ac1_ac2_ac3_firstWarehouseIsDefault_codeIsUpperCase_dayStartDefaults() throws Exception {
        var response = createRequest(body("ist-1")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("IST-1")).andExpect(jsonPath("$.dayStartTime").value("06:00"))
                .andExpect(jsonPath("$.defaultForInbound").value(true)).andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.version").value(0)).andReturn().getResponse();
        assertThat(response.getHeader("Location"))
                .isEqualTo(PATH + "/" + json.readTree(response.getContentAsString()).path("id").asString());
        assertThat(jdbc.sql("SELECT day_start_time::text FROM warehouse").query(String.class).single())
                .as("stored without a time zone shift").isEqualTo("06:00:00");

        createRequest(body("ANK-1").replace("\"name\"", "\"dayStartTime\":\"23:59\",\"name\""))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.defaultForInbound").value(false))
                .andExpect(jsonPath("$.dayStartTime").value("23:59"));
        createRequest(body("Ist-1")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_WAREHOUSE_CODE"));
    }

    @Test
    void uc001_ac5_eventAndAuditMatchTheContract() throws Exception {
        UUID id = create("IST-1");
        assertThat(outboxRows(id)).isEqualTo(2);
        JsonNode event = events(id, "warehouse.WarehouseCreated.v1").getFirst();
        assertThat(event.propertyNames()).containsExactlyInAnyOrder("warehouseId", "code", "name", "address",
                "timeZone", "defaultForInbound", "active", "version", "occurredAt");
        assertThat(event.path("address")).isEqualTo(json.readTree("""
                {"line1":"Dock 1","city":"Istanbul","country":"TR"}"""));
        assertThat(jdbc.sql("SELECT topic FROM outbox_event WHERE subject = ? ORDER BY seq").param(id.toString())
                .query(String.class).list()).containsExactly("warehouse.warehouse.events", "audit.events");
        JsonNode audit = events(id, "audit.AuditRecorded.v1").getFirst();
        assertThat(audit.path("action").asString()).isEqualTo("WAREHOUSE_CREATED");
        assertThat(audit.path("actorId").asString()).isEqualTo(ADMIN_ID.toString());
        assertThat(audit.path("warehouseId").asString()).isEqualTo(id.toString());
        assertThat(audit.has("sellerId")).isFalse();
        assertThat(audit.path("details")).isEqualTo(json.readTree("""
                {"code":"IST-1","name":"Main","defaultForInbound":true}"""));
    }

    @Test
    void uc001_ac5_ifTheAuditEntryCannotBeWritten_nothingRemains() throws Exception {
        executeAsOwner("""
                CREATE FUNCTION fail_audit_for_test() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                  IF NEW.payload->'data'->'details'->>'code' = 'FAIL-1' THEN RAISE EXCEPTION 'failed (test)'; END IF;
                  RETURN NEW;
                END $$;
                CREATE TRIGGER fail_audit_for_test BEFORE INSERT ON outbox_event
                  FOR EACH ROW EXECUTE FUNCTION fail_audit_for_test();
                """);
        try {
            createRequest(body("FAIL-1")).andExpect(status().isInternalServerError());
        } finally {
            executeAsOwner("DROP TRIGGER fail_audit_for_test ON outbox_event; DROP FUNCTION fail_audit_for_test();");
        }
        assertThat(jdbc.sql("SELECT count(*) FROM warehouse").query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE payload->'data'->>'code' = 'FAIL-1'")
                .query(Long.class).single()).isZero();
    }

    @Test
    void uc001_ac6_concurrentFirstWarehouses_allSucceedWithExactlyOneDefault() throws Exception {
        List<Callable<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String content = body("P-" + i);
            calls.add(() -> createRequest(content).andReturn().getResponse().getStatus());
        }
        assertThat(inParallel(calls)).containsOnly(201);
        assertThat(defaults()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "null", value = {
            "code|null", "code|''", "code|-A", "code|'A B'", "code|L33", "name|null", "name|' '", "name|L201",
            "address|null", "address.line1|null", "address.line1|L201", "address.line2|L201", "address.city|null",
            "address.city|L101", "address.postalCode|L21", "address.region|L101", "address.country|null",
            "address.country|tr", "address.country|ZZ", "timeZone|null", "timeZone|Mars/Base", "timeZone|+03:00",
            "dayStartTime|24:00", "dayStartTime|6:00", "dayStartTime|06:00:30"})
    void uc001_ac4_e1_everyFieldRule_returns422WithTheFieldPath(String field, String value) throws Exception {
        ObjectNode content = (ObjectNode) json.readTree(body("IST-1"));
        String[] path = field.split("\\.");
        ObjectNode parent = path.length == 2 ? (ObjectNode) content.get(path[0]) : content;
        String name = path[path.length - 1];
        if (value == null) {
            parent.remove(name);
        } else {
            parent.put(name, value.startsWith("L") ? "A".repeat(Integer.parseInt(value.substring(1))) : value);
        }
        createRequest(json.writeValueAsString(content)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value(field));
    }

    @Test
    void uc001_a2_e3_idempotency() throws Exception {
        String key = UUID.randomUUID().toString();
        String first = send(post(PATH).header("Idempotency-Key", key), ADMIN, body("IST-1"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String replay = send(post(PATH).header("Idempotency-Key", key), ADMIN, body("IST-1"))
                .andExpect(status().isCreated()).andExpect(header().exists("Location"))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(replay)).isEqualTo(json.readTree(first));
        send(post(PATH).header("Idempotency-Key", key), ADMIN, body("IST-2"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        createRequest("{\"code\":").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    // --- 002 list and view

    @Test
    void uc002_ac1_adminSeesAll_sorted_paged() throws Exception {
        create("B-1");
        UUID inactive = create("A-1");
        create("C-1");
        action(inactive, "deactivate", null).andExpect(status().isOk());

        send(get(PATH), ADMIN, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].code").value(contains("C-1", "A-1", "B-1")));
        send(get(PATH).param("sort", "code,asc").param("size", "2"), ADMIN, null)
                .andExpect(jsonPath("$.content[*].code").value(contains("A-1", "B-1")))
                .andExpect(jsonPath("$.content[0].active").value(false))
                .andExpect(jsonPath("$.page.totalElements").value(3));
    }

    @Test
    void uc002_ac2_ac3_staffSeeOnlyTheirMemberships_changesCountAtOnce() throws Exception {
        UUID own = create("W-1");
        UUID other = create("W-2");
        for (String role : List.of(Roles.WAREHOUSE_MANAGER, Roles.WAREHOUSE_WORKER)) {
            UUID user = staffMember(role, "ACTIVE", own);
            String token = token(user, role);
            send(get(PATH), token, null).andExpect(jsonPath("$.content[*].code").value(contains("W-1")));
            send(get(PATH + "/" + own), token, null).andExpect(status().isOk());
            send(get(PATH + "/" + other), token, null).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

            jdbc.sql("DELETE FROM staff_membership WHERE staff_member_id = ?").param(user).update();
            send(get(PATH), token, null).andExpect(jsonPath("$.content.length()").value(0));
            send(get(PATH + "/" + own), token, null).andExpect(status().isNotFound());
        }
    }

    @Test
    void uc002_ac5_a1_inactiveOrUnknownStaff_seeNothing_evenWithWarehousesInTheToken() throws Exception {
        UUID id = create("W-1");
        for (UUID user : List.of(staffMember(Roles.WAREHOUSE_MANAGER, "INACTIVE", id), UUID.randomUUID())) {
            String token = "Bearer " + TestTokens.token(user.toString(), List.of(Roles.WAREHOUSE_MANAGER), null,
                    List.of(id.toString()));
            send(get(PATH), token, null).andExpect(status().isOk()).andExpect(jsonPath("$.content.length()").value(0));
            send(get(PATH + "/" + id), token, null).andExpect(status().isNotFound());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"sort=address", "sort=code,up", "page=-1", "size=101"})
    void uc002_e2_invalidParameters_return400(String parameter) throws Exception {
        String[] parts = parameter.split("=");
        send(get(PATH).param(parts[0], parts[1]), ADMIN, null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    // --- 003 update

    @Test
    void uc003_ac1_ac2_updatesTheFieldsButNotTheCode() throws Exception {
        UUID id = create("IST-1");
        send(put(PATH + "/" + id), ADMIN, update("New", 0).replace("06:00", "07:30").replace("Dock 1", "Dock 2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("New"))
                .andExpect(jsonPath("$.code").value("IST-1")).andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.dayStartTime").value("07:30")).andExpect(jsonPath("$.version").value(1));

        JsonNode event = events(id, "warehouse.WarehouseUpdated.v1").getFirst();
        assertThat(event.path("name").asString()).isEqualTo("New");
        assertThat(event.path("version").asLong()).isEqualTo(1);
        JsonNode details = events(id, "audit.AuditRecorded.v1").getLast().path("details");
        assertThat(details.propertyNames()).containsExactlyInAnyOrder("name", "address", "dayStartTime");
        assertThat(details.path("name")).isEqualTo(json.readTree("{\"old\":\"Main\",\"new\":\"New\"}"));
        assertThat(auditActions(id)).containsExactly("WAREHOUSE_CREATED", "WAREHOUSE_UPDATED");
    }

    @Test
    void uc003_ac3_ac4_ac5_errorsAndNoChange() throws Exception {
        UUID id = create("IST-1");
        send(put(PATH + "/" + id), ADMIN, update("Main", 0)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0));
        assertThat(outboxRows(id)).as("unchanged: no event, no audit").isEqualTo(2);

        send(put(PATH + "/" + id), ADMIN, update("New", 7)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        send(put(PATH + "/" + id), ADMIN, update("New", 0).replace("Europe/Istanbul", "Nowhere"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.errors[0].field").value("timeZone"));
        send(put(PATH + "/" + id), ADMIN, update("New", 0).replace("\"dayStartTime\":\"06:00\",", ""))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.errors[0].field").value("dayStartTime"));
        send(put(PATH + "/" + id), ADMIN, update("New", 0).replace("\"version\":0,", ""))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.errors[0].field").value("version"));
        send(put(PATH + "/" + UUID.randomUUID()), ADMIN, update("New", 0)).andExpect(status().isNotFound());
    }

    // --- 004 deactivate / reactivate

    @Test
    void uc004_deactivateAndReactivate() throws Exception {
        UUID byDefault = create("W-1");
        UUID id = create("W-2");
        action(byDefault, "deactivate", null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("DEFAULT_WAREHOUSE_REQUIRED"));
        action(id, "reactivate", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        action(id, "deactivate", "{\"version\":9}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));

        action(id, "deactivate", "{\"version\":0}").andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false)).andExpect(jsonPath("$.version").value(1));
        action(id, "deactivate", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        send(put(PATH + "/" + id), ADMIN, update("Still editable", 1)).andExpect(status().isOk());
        action(id, "reactivate", null).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true));

        assertThat(events(id, "warehouse.WarehouseDeactivated.v1")).hasSize(1)
                .first().matches(e -> !e.path("active").asBoolean());
        assertThat(events(id, "warehouse.WarehouseUpdated.v1")).hasSize(2)
                .last().matches(e -> e.path("active").asBoolean());
        assertThat(auditActions(id)).containsExactly("WAREHOUSE_CREATED", "WAREHOUSE_DEACTIVATED",
                "WAREHOUSE_UPDATED", "WAREHOUSE_REACTIVATED");
        action(UUID.randomUUID(), "deactivate", null).andExpect(status().isNotFound());
    }

    // --- 005 default for inbound

    @Test
    void uc005_ac1_movesTheFlagWithTwoEventsAndOneAuditEntry() throws Exception {
        UUID old = create("W-1");
        UUID target = create("W-2");
        action(target, "make-default-for-inbound", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.defaultForInbound").value(true)).andExpect(jsonPath("$.version").value(1));

        assertThat(events(old, "warehouse.WarehouseUpdated.v1")).singleElement()
                .matches(e -> !e.path("defaultForInbound").asBoolean() && e.path("version").asLong() == 1);
        assertThat(events(target, "warehouse.WarehouseUpdated.v1")).singleElement()
                .matches(e -> e.path("defaultForInbound").asBoolean());
        assertThat(auditActions(old)).containsExactly("WAREHOUSE_CREATED");
        assertThat(auditActions(target)).containsExactly("WAREHOUSE_CREATED", "DEFAULT_INBOUND_WAREHOUSE_CHANGED");
        assertThat(events(target, "audit.AuditRecorded.v1").getLast().path("details")).isEqualTo(json.readTree(
                "{\"previousWarehouseId\":\"%s\",\"newWarehouseId\":\"%s\"}".formatted(old, target)));
    }

    @Test
    void uc005_ac2_ac4_inactiveTargetIsRefused_currentDefaultIsANoOp() throws Exception {
        UUID current = create("W-1");
        UUID inactive = create("W-2");
        action(inactive, "deactivate", null).andExpect(status().isOk());

        action(inactive, "make-default-for-inbound", null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("WAREHOUSE_INACTIVE"));
        action(current, "make-default-for-inbound", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0));
        action(current, "make-default-for-inbound", "{\"version\":4}").andExpect(status().isConflict());
        action(UUID.randomUUID(), "make-default-for-inbound", null).andExpect(status().isNotFound());
        assertThat(outboxRows(current)).isEqualTo(2);
    }

    @Test
    void uc005_ac3_concurrentMovesCreatesAndDeactivations_keepExactlyOneActiveDefault() throws Exception {
        create("W-0");
        List<Callable<Integer>> calls = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            UUID id = create("W-" + i);
            String content = body("N-" + i);
            calls.add(() -> action(id, "make-default-for-inbound", null).andReturn().getResponse().getStatus());
            calls.add(() -> action(id, "deactivate", null).andReturn().getResponse().getStatus());
            calls.add(() -> createRequest(content).andReturn().getResponse().getStatus());
        }
        assertThat(inParallel(calls)).allMatch(s -> s == 200 || s == 201 || s == 422);
        assertThat(defaults()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT active FROM warehouse WHERE default_for_inbound").query(Boolean.class).single()).isTrue();
    }

    // --- authorization

    @Test
    void onlyAdminsWrite_sellersSeeNothing_noTokenIs401() throws Exception {
        UUID id = create("W-1");
        List<MockHttpServletRequestBuilder> writes = List.of(post(PATH), put(PATH + "/" + id),
                post(PATH + "/" + id + "/deactivate"), post(PATH + "/" + id + "/reactivate"),
                post(PATH + "/" + id + "/make-default-for-inbound"));
        for (int i = 0; i < writes.size(); i++) {
            String content = i == 0 ? body("X-1") : update("X", 0);
            String role = i % 2 == 0 ? Roles.WAREHOUSE_MANAGER : Roles.WAREHOUSE_WORKER;
            send(writes.get(i), token(staffMember(role, "ACTIVE", id), role), content).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        String seller = token(UUID.randomUUID(), Roles.SELLER);
        send(get(PATH), seller, null).andExpect(status().isForbidden());
        send(get(PATH + "/" + id), seller, null).andExpect(status().isForbidden());
        send(post(PATH), seller, body("X-2")).andExpect(status().isForbidden());
        mvc.perform(get(PATH + "/" + id)).andExpect(status().isUnauthorized());
    }
}
