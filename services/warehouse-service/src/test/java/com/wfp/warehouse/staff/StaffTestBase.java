package com.wfp.warehouse.staff;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.support.IntegrationTestBase;
import com.wfp.warehouse.support.TestTokens;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Two warehouses, an admin and helpers for the staff API. */
abstract class StaffTestBase extends IntegrationTestBase {

    static final String PATH = "/api/v1/staff-members";

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    final UUID adminUser = UUID.randomUUID();
    final String admin = bearer(adminUser, Roles.ADMIN);
    UUID w1;
    UUID w2;

    static String bearer(UUID user, String role) {
        // the claim is wrong on purpose: this service takes the scope from its own memberships
        String seller = role.equals(Roles.SELLER) ? UUID.randomUUID().toString() : null;
        return "Bearer " + TestTokens.token(user.toString(), List.of(role), seller,
                List.of(UUID.randomUUID().toString()));
    }

    @BeforeEach
    void cleanDatabase() {
        for (String table : List.of("staff_membership", "staff_member", "location", "warehouse")) {
            jdbc.sql("DELETE FROM " + table).update();
        }
        w1 = warehouse("W1", true);
        w2 = warehouse("W2", true);
    }

    UUID warehouse(String code, boolean active) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO warehouse (id, code, name, address_line1, address_city, address_country, time_zone, active,
                    deactivated_at, created_by)
                VALUES (?, ?, ?, 'Street 1', 'Berlin', 'DE', 'Europe/Berlin', ?, CASE WHEN ? THEN NULL ELSE now() END, ?)""")
                .params(id, code, code + " name", active, active, adminUser).update();
        return id;
    }

    static Map<String, Object> body(String username, List<UUID> warehouses) {
        return new java.util.LinkedHashMap<>(Map.of("firstName", "Jane", "lastName", "Doe", "username", username,
                "email", username + "@example.test", "role", "WAREHOUSE_WORKER", "warehouseIds", warehouses));
    }

    ResultActions create(String token, String key, Object body) throws Exception {
        var request = post(PATH).contentType(MediaType.APPLICATION_JSON)
                .content(body instanceof String text ? text : json.writeValueAsString(body));
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, token);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mvc.perform(request);
    }

    ResultActions fetch(String token, String path) throws Exception {
        // URI.create keeps the percent encoding of the query as it is
        var request = get(URI.create(PATH + path));
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, token);
        }
        return mvc.perform(request);
    }

    JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    Map<String, Object> member(String username) {
        return jdbc.sql("SELECT s.*, j.status AS sync_status, j.last_error_code, j.last_error_message, j.attempts, "
                        + "j.synced_revision FROM staff_member s JOIN keycloak_sync_job j ON j.staff_member_id = s.id "
                        + "WHERE s.username = ?")
                .param(username).query().singleRow();
    }

    List<JsonNode> audits(Object staffMemberId) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? ORDER BY seq")
                .param(staffMemberId.toString()).query(String.class).list().stream().map(json::readTree).toList();
    }
}
