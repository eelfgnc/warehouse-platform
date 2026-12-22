package com.wfp.warehouse.location;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sun.net.httpserver.HttpServer;
import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.support.IntegrationTestBase;
import com.wfp.warehouse.support.TestTokens;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * UC-WAREHOUSE-006 to 009. A test name starts with the use case, then criterion (ac) or flow (a, e). inventory-service
 * is a small HTTP server that follows the contract of UC-INVENTORY-020.
 */
class LocationIntegrationTest extends IntegrationTestBase {

    private static final String PATH = "/api/v1/locations";
    private static final String EMPTY = answer(false, 0);
    private static final HttpServer INVENTORY = startInventory();
    private static final List<String> CALLS = new CopyOnWriteArrayList<>();
    private static volatile int inventoryStatus;
    private static volatile String inventoryBody;
    private static volatile long inventoryDelayMillis;

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    UUID w1;
    UUID w2;
    UUID managerId;
    String manager;
    String worker;
    String admin;

    @DynamicPropertySource
    static void inventoryProperties(DynamicPropertyRegistry registry) {
        registry.add("warehouse.inventory.url", () -> "http://localhost:" + INVENTORY.getAddress().getPort());
        registry.add("warehouse.inventory.read-timeout", () -> "500ms");
    }

    private static HttpServer startInventory() {
        try {
            var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.setExecutor(Executors.newCachedThreadPool(r -> {
                var thread = new Thread(r);
                thread.setDaemon(true);
                return thread;
            }));
            server.createContext("/", exchange -> {
                CALLS.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
                        + exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION));
                try {
                    Thread.sleep(inventoryDelayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                byte[] body = inventoryBody.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(inventoryStatus, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterAll
    static void stopInventory() {
        INVENTORY.stop(0);
    }

    private static String answer(boolean occupied, int count) {
        return """
                {"locationId":"%s","occupied":%s,"stockItemCount":%d,"inventoryUnitCount":0,"quarantineLotCount":0}"""
                .formatted(UUID.randomUUID(), occupied, count);
    }

    @BeforeEach
    void twoWarehousesWithStaff() {
        for (String table : List.of("staff_membership", "staff_member", "location", "warehouse")) {
            jdbc.sql("DELETE FROM " + table).update();
        }
        CALLS.clear();
        inventoryStatus = 200;
        inventoryBody = EMPTY;
        inventoryDelayMillis = 0;
        w1 = warehouse("W1");
        w2 = warehouse("W2");
        managerId = staffMember(Roles.WAREHOUSE_MANAGER, w1);
        manager = token(managerId, Roles.WAREHOUSE_MANAGER);
        worker = token(staffMember(Roles.WAREHOUSE_WORKER, w1), Roles.WAREHOUSE_WORKER);
        admin = token(UUID.randomUUID(), Roles.ADMIN);
    }

    private UUID warehouse(String code) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO warehouse (id, code, name, address_line1, address_city, address_country, time_zone, created_by)
                VALUES (?, ?, 'W', 'Dock', 'Istanbul', 'TR', 'Europe/Istanbul', ?)""").params(id, code, id).update();
        return id;
    }

    private void setWarehouseActive(UUID id, boolean active) {
        jdbc.sql("UPDATE warehouse SET active = ?, deactivated_at = CASE WHEN ? THEN NULL ELSE now() END WHERE id = ?")
                .params(active, active, id).update();
    }

    private UUID staffMember(String role, UUID warehouse) {
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO staff_member (id, keycloak_user_id, username, first_name, last_name, email, role, status, created_by)
                VALUES (?, ?, ?, 'A', 'B', ?, ?, 'ACTIVE', ?)""")
                .params(user, user, "u-" + user, user + "@example.com", role, user).update();
        jdbc.sql("INSERT INTO staff_membership (staff_member_id, warehouse_id, created_by) VALUES (?, ?, ?)")
                .params(user, warehouse, user).update();
        return user;
    }

    private static String token(UUID user, String role) {
        return "Bearer " + TestTokens.token(user.toString(), List.of(role),
                role.equals(Roles.SELLER) ? UUID.randomUUID().toString() : null, null);
    }

    private static String body(UUID warehouse, String code, String type) {
        return "{\"warehouseId\":\"%s\",\"code\":\"%s\",\"type\":\"%s\"}".formatted(warehouse, code, type);
    }

    private static String update(String code, String type, long version) {
        return "{\"code\":\"%s\",\"type\":\"%s\",\"version\":%d}".formatted(code, type, version);
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String token, String content) throws Exception {
        request.header(HttpHeaders.AUTHORIZATION, token);
        return mvc.perform(content == null ? request : request.contentType(MediaType.APPLICATION_JSON).content(content));
    }

    private UUID create(UUID warehouse, String code, String type) throws Exception {
        String response = send(post(PATH), admin, body(warehouse, code, type)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).path("id").asString());
    }

    private ResultActions action(UUID id, String action, String token, String content) throws Exception {
        return send(post(PATH + "/" + id + "/" + action), token, content);
    }

    private List<JsonNode> events(UUID id, String type) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? AND event_type = ? ORDER BY seq")
                .params(id.toString(), type).query(String.class).list().stream()
                .map(p -> json.readTree(p).path("data")).toList();
    }

    private List<String> auditActions(UUID id) {
        return events(id, "audit.AuditRecorded.v1").stream().map(d -> d.path("action").asString()).toList();
    }

    private void assertUntouchedSinceCreation(UUID id) {
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE subject = ?").param(id.toString())
                .query(Long.class).single()).as("only the created event and its audit entry").isEqualTo(2);
        assertThat(jdbc.sql("SELECT version FROM location WHERE id = ?").param(id).query(Long.class).single()).isZero();
    }

    // --- 006 create

    @Test
    void uc006_ac1_managerCreates_codeIsUpperCase_eventAndAuditAreWritten() throws Exception {
        var response = send(post(PATH), manager, body(w1, " a-01.b_2 ", "STORAGE")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("A-01.B_2")).andExpect(jsonPath("$.type").value("STORAGE"))
                .andExpect(jsonPath("$.warehouseId").value(w1.toString())).andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.version").value(0)).andReturn().getResponse();
        UUID id = UUID.fromString(json.readTree(response.getContentAsString()).path("id").asString());
        assertThat(response.getHeader("Location")).isEqualTo(PATH + "/" + id);

        JsonNode event = events(id, "warehouse.LocationCreated.v1").getFirst();
        assertThat(event.propertyNames()).containsExactlyInAnyOrder("locationId", "warehouseId", "code", "type",
                "active", "version", "occurredAt");
        assertThat(jdbc.sql("SELECT topic FROM outbox_event WHERE subject = ? ORDER BY seq").param(id.toString())
                .query(String.class).list()).containsExactly("warehouse.location.events", "audit.events");
        JsonNode audit = events(id, "audit.AuditRecorded.v1").getFirst();
        assertThat(audit.path("action").asString()).isEqualTo("LOCATION_CREATED");
        assertThat(audit.path("resourceType").asString()).isEqualTo("LOCATION");
        assertThat(audit.path("actorId").asString()).isEqualTo(managerId.toString());
        assertThat(audit.path("warehouseId").asString()).isEqualTo(w1.toString());
        assertThat(audit.path("details")).isEqualTo(json.readTree("{\"code\":\"A-01.B_2\",\"type\":\"STORAGE\"}"));
    }

    @Test
    void uc006_ac2_ac3_ac4_a1_warehouseAndCodeRules() throws Exception {
        create(w1, "A-1", "STORAGE");
        send(post(PATH), manager, body(w1, "a-1", "PACKING")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_LOCATION_CODE"));
        create(w2, "A-1", "STORAGE");
        for (UUID foreign : List.of(w2, UUID.randomUUID())) {
            send(post(PATH), manager, body(foreign, "B-1", "STORAGE")).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        send(post(PATH), admin, body(UUID.randomUUID(), "B-1", "STORAGE")).andExpect(status().isNotFound());
        setWarehouseActive(w1, false);
        send(post(PATH), manager, body(w1, "B-1", "STORAGE")).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("WAREHOUSE_INACTIVE"));
    }

    @Test
    void uc006_ac3_parallelCreatesWithTheSameCode_onlyOneWins() throws Exception {
        var go = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(6)) {
            var results = java.util.stream.IntStream.range(0, 6).mapToObj(i -> pool.submit(() -> {
                go.await();
                return send(post(PATH), admin, body(w1, "A-1", "STORAGE")).andReturn().getResponse().getStatus();
            })).toList();
            go.countDown();
            for (var result : results) {
                statuses.add(result.get());
            }
        }
        assertThat(statuses).containsOnlyOnce(201).allMatch(s -> s == 201 || s == 409);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{'code':'A','type':'STORAGE'}|warehouseId", "{'warehouseId':'W','type':'STORAGE'}|code",
            "{'warehouseId':'W','code':'','type':'STORAGE'}|code", "{'warehouseId':'W','code':'.A','type':'STORAGE'}|code",
            "{'warehouseId':'W','code':'A B','type':'STORAGE'}|code", "{'warehouseId':'W','code':'L65','type':'STORAGE'}|code",
            "{'warehouseId':'W','code':'A'}|type", "{'warehouseId':'W','code':'A','type':'SHELF'}|type"}, quoteCharacter = '~')
    void uc006_e4_invalidFields_return422(String content, String field) throws Exception {
        String request = content.replace('\'', '"').replace("\"W\"", "\"" + w1 + "\"").replace("L65", "A".repeat(65));
        send(post(PATH), manager, request).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value(field));
    }

    @Test
    void uc006_a2_idempotency() throws Exception {
        String key = UUID.randomUUID().toString();
        for (int i = 0; i < 2; i++) {
            send(post(PATH).header("Idempotency-Key", key), manager, body(w1, "A-1", "STORAGE"))
                    .andExpect(status().isCreated()).andExpect(header().exists("Location"));
        }
        send(post(PATH).header("Idempotency-Key", key), manager, body(w1, "A-2", "STORAGE"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    // --- 007 list and view

    @Test
    void uc007_ac1_ac5_staffSeeOnlyTheirWarehouses() throws Exception {
        UUID own = create(w1, "B-1", "STORAGE");
        create(w1, "A-1", "PACKING");
        UUID foreign = create(w2, "C-1", "STORAGE");
        for (String staff : List.of(worker, manager)) {
            send(get(PATH), staff, null).andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[*].code").value(contains("A-1", "B-1")));
            send(get(PATH).param("warehouseId", w2.toString()), staff, null).andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(0)).andExpect(jsonPath("$.page.totalElements").value(0));
            send(get(PATH + "/" + own), staff, null).andExpect(status().isOk());
            send(get(PATH + "/" + foreign), staff, null).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        send(get(PATH + "/" + foreign), admin, null).andExpect(status().isOk());
        send(get(PATH), admin, null).andExpect(jsonPath("$.page.totalElements").value(3));
        send(get(PATH).param("warehouseId", w2.toString()), admin, null)
                .andExpect(jsonPath("$.content[*].code").value(contains("C-1")));
        send(get(PATH), token(UUID.randomUUID(), Roles.WAREHOUSE_WORKER), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    void uc007_ac2_ac3_ac4_filtersAndSort() throws Exception {
        create(w1, "A-01-1", "STORAGE");
        create(w1, "A-01-2", "QUARANTINE");
        create(w1, "A_01", "STORAGE");
        create(w1, "B-A-01", "RECEIVING");
        UUID inactive = create(w1, "Q-9", "QUARANTINE");
        action(inactive, "deactivate", manager, null).andExpect(status().isOk());

        send(get(PATH).param("q", "a-01"), worker, null)
                .andExpect(jsonPath("$.content[*].code").value(contains("A-01-1", "A-01-2")));
        send(get(PATH).param("q", "a_"), worker, null).andExpect(jsonPath("$.content[*].code").value(contains("A_01")));
        send(get(PATH).param("q", "%"), worker, null).andExpect(jsonPath("$.content.length()").value(0));
        send(get(PATH).param("type", "QUARANTINE").param("active", "true"), worker, null)
                .andExpect(jsonPath("$.content[*].code").value(contains("A-01-2")));
        send(get(PATH).param("type", "", "QUARANTINE").param("active", "true"), worker, null)
                .andExpect(jsonPath("$.content[*].code").value(contains("A-01-2")));
        send(get(PATH).param("type", "QUARANTINE", "RECEIVING").param("sort", "type,desc", "code,desc"), worker, null)
                .andExpect(jsonPath("$.content[*].code").value(contains("B-A-01", "Q-9", "A-01-2")));
        send(get(PATH).param("sort", "createdAt,desc").param("size", "1"), worker, null)
                .andExpect(jsonPath("$.content[*].code").value(contains("Q-9")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"sort=version", "sort=code,up", "type=SHELF", "active=yes", "warehouseId=1", "size=101", "page=-1"})
    void uc007_e2_invalidParameters_return400(String parameter) throws Exception {
        String[] parts = parameter.split("=");
        send(get(PATH).param(parts[0], parts[1]), worker, null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    // --- 008 update

    @Test
    void uc008_ac1_ac8_codeChange_doesNotAskInventory() throws Exception {
        UUID id = create(w1, "A-1", "STORAGE");
        inventoryBody = answer(true, 3);
        send(put(PATH + "/" + id), manager, update("a-2", "STORAGE", 0)).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("A-2")).andExpect(jsonPath("$.version").value(1));
        assertThat(CALLS).isEmpty();
        assertThat(events(id, "warehouse.LocationUpdated.v1")).singleElement()
                .matches(e -> e.path("code").asString().equals("A-2") && e.path("version").asLong() == 1);
        assertThat(events(id, "audit.AuditRecorded.v1").getLast().path("details"))
                .isEqualTo(json.readTree("{\"code\":{\"old\":\"A-1\",\"new\":\"A-2\"}}"));
    }

    @Test
    void uc008_ac7_a4_typeChangeOfAnEmptyLocation_asksInventoryWithTheCallersToken() throws Exception {
        UUID id = create(w1, "A-1", "STORAGE");
        send(put(PATH + "/" + id), manager, update("A-1", "PACKING", 0)).andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("PACKING"));
        assertThat(CALLS).containsExactly("GET /internal/v1/locations/" + id + "/occupancy " + manager);
        assertThat(events(id, "warehouse.LocationUpdated.v1")).singleElement()
                .matches(e -> e.path("type").asString().equals("PACKING"));
        assertThat(auditActions(id)).containsExactly("LOCATION_CREATED", "LOCATION_UPDATED");
    }

    @Test
    void uc008_ac6_typeChangeOfAnOccupiedLocation_returns409AndChangesNothing() throws Exception {
        UUID id = create(w1, "A-1", "STORAGE");
        inventoryBody = answer(true, 3);
        send(put(PATH + "/" + id), manager, update("A-2", "PACKING", 0)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LOCATION_NOT_EMPTY"));
        assertUntouchedSinceCreation(id);
    }

    @Test
    void uc008_ac2_ac3_ac4_ac5_duplicateForeignStaleAndUnchanged() throws Exception {
        UUID id = create(w1, "A-1", "STORAGE");
        create(w1, "A-2", "STORAGE");
        UUID foreign = create(w2, "A-1", "STORAGE");
        send(put(PATH + "/" + id), manager, update("a-2", "STORAGE", 0)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_LOCATION_CODE"));
        send(put(PATH + "/" + foreign), manager, update("A-9", "STORAGE", 0)).andExpect(status().isNotFound());
        send(put(PATH + "/" + id), manager, update("A-9", "STORAGE", 5)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        send(put(PATH + "/" + id), manager, "{\"code\":\"A-9\",\"type\":\"STORAGE\"}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.errors[0].field").value("version"));
        send(put(PATH + "/" + id), manager, update("a-1", "STORAGE", 0)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0));
        assertUntouchedSinceCreation(id);
        assertUntouchedSinceCreation(foreign);
    }

    // --- 009 deactivate / reactivate

    @Test
    void uc009_ac1_ac4_deactivateAndReactivate() throws Exception {
        UUID id = create(w1, "A-1", "STORAGE");
        action(id, "reactivate", manager, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        action(id, "deactivate", manager, "{\"version\":4}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        assertThat(CALLS).isEmpty();

        action(id, "deactivate", manager, "{\"version\":0}").andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));
        action(id, "deactivate", manager, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        send(put(PATH + "/" + id), manager, update("A-2", "STORAGE", 1)).andExpect(status().isOk());
        action(id, "reactivate", manager, null).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true));

        assertThat(CALLS).as("reactivation needs no check").hasSize(1);
        assertThat(events(id, "warehouse.LocationDeactivated.v1")).singleElement()
                .matches(e -> !e.path("active").asBoolean());
        assertThat(events(id, "warehouse.LocationUpdated.v1")).last().matches(e -> e.path("active").asBoolean());
        assertThat(auditActions(id)).containsExactly("LOCATION_CREATED", "LOCATION_DEACTIVATED", "LOCATION_UPDATED",
                "LOCATION_REACTIVATED");
    }

    @Test
    void uc009_ac2_ac7_occupiedLocationStaysActive_untilItsStockIsMoved() throws Exception {
        UUID id = create(w1, "A-1", "STORAGE");
        inventoryBody = answer(true, 2);
        String key = UUID.randomUUID().toString();
        send(post(PATH + "/" + id + "/deactivate").header("Idempotency-Key", key), manager, null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LOCATION_NOT_EMPTY"));
        assertUntouchedSinceCreation(id);

        inventoryBody = EMPTY;
        send(post(PATH + "/" + id + "/deactivate").header("Idempotency-Key", key), manager, null)
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"500|{}|0", "404|{}|0", "200|{}|0", "200|not json|0", "302|{}|0",
            "200|{\"occupied\":false}|1500"})
    void uc009_ac3_uc008_ac9_noClearAnswerFromInventory_returns503AndChangesNothing(int status, String body, long delay)
            throws Exception {
        UUID id = create(w1, "A-1", "STORAGE");
        inventoryStatus = status;
        inventoryBody = body;
        inventoryDelayMillis = delay;
        action(id, "deactivate", manager, null).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE")).andExpect(header().exists("Retry-After"));
        send(put(PATH + "/" + id), manager, update("A-1", "PACKING", 0)).andExpect(status().isServiceUnavailable());
        assertUntouchedSinceCreation(id);
    }

    @Test
    void uc009_ac5_a1_inactiveWarehouse_allowsDeactivationButNotReactivation() throws Exception {
        UUID id = create(w1, "A-1", "STORAGE");
        setWarehouseActive(w1, false);
        action(id, "deactivate", manager, null).andExpect(status().isOk());
        action(id, "reactivate", manager, null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("WAREHOUSE_INACTIVE"));
    }

    // --- authorization

    @Test
    void workersOnlyRead_managersOfOtherWarehousesGet404_sellersGet403() throws Exception {
        UUID id = create(w1, "A-1", "STORAGE");
        String otherManager = token(staffMember(Roles.WAREHOUSE_MANAGER, w2), Roles.WAREHOUSE_MANAGER);
        String seller = token(UUID.randomUUID(), Roles.SELLER);
        for (String forbidden : List.of(worker, seller)) {
            send(post(PATH), forbidden, body(w1, "B-1", "STORAGE")).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            send(put(PATH + "/" + id), forbidden, update("B-1", "STORAGE", 0)).andExpect(status().isForbidden());
            action(id, "deactivate", forbidden, null).andExpect(status().isForbidden());
            action(id, "reactivate", forbidden, null).andExpect(status().isForbidden());
        }
        action(id, "deactivate", otherManager, null).andExpect(status().isNotFound());
        action(id, "reactivate", otherManager, null).andExpect(status().isNotFound());
        send(get(PATH), seller, null).andExpect(status().isForbidden());
        send(get(PATH + "/" + id), seller, null).andExpect(status().isForbidden());
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        assertThat(CALLS).isEmpty();
    }
}
