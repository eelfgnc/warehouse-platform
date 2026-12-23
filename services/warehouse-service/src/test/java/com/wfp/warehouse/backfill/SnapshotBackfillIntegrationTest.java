package com.wfp.warehouse.backfill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.support.IntegrationTestBase;
import com.wfp.warehouse.support.TestTokens;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** UC-WAREHOUSE-029; names cite the acceptance criterion (ac) or error flow (e). */
class SnapshotBackfillIntegrationTest extends IntegrationTestBase {

    private static final String WAREHOUSES = "/internal/v1/warehouses";
    private static final String LOCATIONS = "/internal/v1/locations";

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    @BeforeEach
    void emptyTables() {
        for (String table : List.of("staff_membership", "staff_member", "location", "warehouse")) {
            jdbc.sql("DELETE FROM " + table).update();
        }
    }

    private static String token(String role) {
        return "Bearer " + TestTokens.token(UUID.randomUUID().toString(), List.of(role),
                role.equals(Roles.SELLER) ? UUID.randomUUID().toString() : null, null);
    }

    private UUID warehouse(String code, boolean active) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO warehouse (id, code, name, address_line1, address_city, address_country, time_zone,
                    created_by, active, deactivated_at, version)
                VALUES (?, ?, 'W', 'Dock', 'Istanbul', 'TR', 'Europe/Istanbul', ?, ?,
                    CASE WHEN ? THEN NULL ELSE now() END, 4)""").params(id, code, id, active, active).update();
        return id;
    }

    private UUID location(UUID warehouse, String code, boolean active) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO location (id, warehouse_id, code, type, created_by, active, deactivated_at)
                VALUES (?, ?, ?, 'STORAGE', ?, ?, CASE WHEN ? THEN NULL ELSE now() END)""")
                .params(id, warehouse, code, id, active, active).update();
        return id;
    }

    private ResultActions read(String token, String path, String... params) throws Exception {
        var request = get(path).header(HttpHeaders.AUTHORIZATION, token);
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return mvc.perform(request);
    }

    private JsonNode content(String path, String... params) throws Exception {
        return json.readTree(read(token(Roles.SERVICE), path, params).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString()).path("content");
    }

    private static List<String> values(JsonNode content, String field) {
        List<String> values = new ArrayList<>();
        content.forEach(item -> values.add(item.path(field).asString()));
        return values;
    }

    private static List<String> sorted(List<UUID> ids) {
        return ids.stream().map(UUID::toString).sorted().toList();
    }

    @Test
    void ac1_allWarehousesInclInactive_withTheEventFields() throws Exception {
        UUID active = warehouse("W1", true);
        UUID inactive = warehouse("W2", false);
        JsonNode content = content(WAREHOUSES);
        assertThat(values(content, "warehouseId")).isEqualTo(sorted(List.of(active, inactive)));
        assertThat(values(content, "active")).containsExactlyInAnyOrder("true", "false");
        assertThat(content.get(0).propertyNames()).containsExactlyInAnyOrder("warehouseId", "code", "name", "address",
                "timeZone", "defaultForInbound", "active", "version");
        assertThat(content.get(0).path("version").asLong()).isEqualTo(4);
        assertThat(content.get(0).path("address").path("city").asString()).isEqualTo("Istanbul");
    }

    @Test
    void ac2_pagesVisitEveryLocationOnce_orderedById_inclInactive() throws Exception {
        UUID w1 = warehouse("W1", true);
        UUID w2 = warehouse("W2", false);
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            ids.add(location(i % 2 == 0 ? w1 : w2, "A-" + i, i != 3));
        }
        List<String> read = new ArrayList<>();
        for (int page = 0; page < 4; page++) {
            read.addAll(values(content(LOCATIONS, "size", "2", "page", String.valueOf(page)), "locationId"));
        }
        assertThat(read).isEqualTo(sorted(ids));
        read(token(Roles.SERVICE), LOCATIONS, "size", "2").andExpect(jsonPath("$.page.totalElements").value(7));
        assertThat(content(LOCATIONS).get(0).propertyNames()).containsExactlyInAnyOrder("locationId", "warehouseId",
                "code", "type", "active", "version");
    }

    @Test
    void updatedFrom_isInclusive() throws Exception {
        UUID w1 = warehouse("W1", true);
        UUID w2 = warehouse("W2", true);
        UUID l1 = location(w1, "A-1", true);
        UUID l2 = location(w1, "A-2", true);
        for (String table : List.of("warehouse", "location")) {
            jdbc.sql("UPDATE " + table + " SET updated_at = '2026-01-01T10:00:00Z'").update();
            jdbc.sql("UPDATE " + table + " SET updated_at = '2026-01-01T09:59:59.999Z' WHERE id IN (?, ?)").params(w1, l1)
                    .update();
        }
        String from = "2026-01-01T10:00:00Z";
        assertThat(values(content(WAREHOUSES, "updatedFrom", from), "warehouseId")).containsExactly(w2.toString());
        assertThat(values(content(LOCATIONS, "updatedFrom", from), "locationId")).containsExactly(l2.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {WAREHOUSES, LOCATIONS})
    void ac4_e1_e2_serviceTokensOnly(String path) throws Exception {
        for (String role : List.of(Roles.ADMIN, Roles.WAREHOUSE_MANAGER, Roles.WAREHOUSE_WORKER, Roles.SELLER)) {
            read(token(role), path).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @CsvSource({"page,-1", "page,21474837", "size,0", "size,101", "updatedFrom,yesterday",
            "updatedFrom,+20000-01-01T00:00:00Z"})
    void e3_invalidParameters(String name, String value) throws Exception {
        for (String path : List.of(WAREHOUSES, LOCATIONS)) {
            read(token(Roles.SERVICE), path, name, value).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
    }
}
