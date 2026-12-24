package com.wfp.warehouse.devseed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.support.IntegrationTestBase;
import com.wfp.warehouse.support.TestTokens;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;

/** Issue #66: the sample data of the Spring profile {@code dev}. */
class DevSeedIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired com.wfp.warehouse.warehouse.WarehouseService warehouses;
    @Autowired com.wfp.warehouse.location.LocationService locations;
    @Autowired org.springframework.context.ApplicationContext context;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;

    @BeforeEach
    @AfterEach
    void emptyTables() {
        for (String table : List.of("staff_membership", "staff_member", "location", "warehouse")) {
            jdbc.sql("DELETE FROM " + table).update();
        }
        jdbc.sql("DELETE FROM outbox_event WHERE payload::text LIKE ?").param("%" + DevSeed.WAREHOUSE + "%").update();
    }

    /** The bean does not exist in the tests, so the transaction of {@code run} is opened here. */
    private void seed() {
        tx.executeWithoutResult(s -> new DevSeed(warehouses, locations, jdbc).run(null));
    }

    private long count(String sql, Object... params) {
        return jdbc.sql("SELECT count(*) FROM " + sql).params(params).query(Long.class).single();
    }

    @Test
    void onlyInProfileDev() {
        assertThat(DevSeed.class.getAnnotation(Profile.class).value()).containsExactly("dev");
        assertThat(context.getBeansOfType(DevSeed.class)).isEmpty();
    }

    @Test
    void startingTwiceCreatesTheDataOnce_withEvents() {
        seed();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        seed();
        assertThat(jdbc.sql("SELECT id FROM warehouse WHERE code = 'WH1' AND default_for_inbound AND active "
                + "AND time_zone = 'Europe/Berlin'").query(UUID.class).list()).containsExactly(DevSeed.WAREHOUSE);
        assertThat(jdbc.sql("SELECT code || ' ' || type FROM location ORDER BY code").query(String.class).list())
                .containsExactly("A-01-01 STORAGE", "A-01-02 STORAGE", "A-01-03 STORAGE", "A-01-04 STORAGE",
                        "A-01-05 STORAGE", "PCK-01 PACKING", "Q-01 QUARANTINE", "RCV-01 RECEIVING", "SHP-01 SHIPPING");
        assertThat(count("staff_member s JOIN staff_membership m ON m.staff_member_id = s.id WHERE s.status = 'ACTIVE' "
                + "AND m.warehouse_id = ? AND (s.id, s.keycloak_user_id, s.role) IN ((?, ?, 'WAREHOUSE_MANAGER'), "
                + "(?, ?, 'WAREHOUSE_WORKER'))", DevSeed.WAREHOUSE, DevSeed.MANAGER, DevSeed.MANAGER_USER, DevSeed.WORKER,
                DevSeed.WORKER_USER)).isEqualTo(2);
        assertThat(count("keycloak_sync_job WHERE status = 'SYNCED'")).isEqualTo(2);
        String own = "payload::text LIKE '%" + DevSeed.WAREHOUSE + "%'";
        assertThat(count("outbox_event WHERE event_type = 'warehouse.WarehouseCreated.v1' AND " + own)).isEqualTo(1);
        assertThat(count("outbox_event WHERE event_type = 'warehouse.LocationCreated.v1' AND " + own)).isEqualTo(9);
        assertThat(count("outbox_event WHERE event_type = 'audit.AuditRecorded.v1' AND payload::text LIKE '%"
                + DevSeed.ADMIN_USER + "%' AND " + own)).isEqualTo(10);
    }

    @Test
    void theSampleManagerSeesTheWarehouseAndItsLocations() throws Exception {
        seed();
        String token = "Bearer " + TestTokens.token(DevSeed.MANAGER_USER.toString(), List.of(Roles.WAREHOUSE_MANAGER),
                null, List.of(DevSeed.WAREHOUSE.toString()));
        mvc.perform(get("/api/v1/warehouses").header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1)).andExpect(jsonPath("$.content[0].code").value("WH1"));
        mvc.perform(get("/api/v1/locations").header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(9));
    }

    @Test
    void aDatabaseWithAWarehouseIsLeftAlone() {
        jdbc.sql("""
                INSERT INTO warehouse (id, code, name, address_line1, address_city, address_country, time_zone, created_by)
                VALUES (gen_random_uuid(), 'MINE', 'W', 'Dock', 'Izmir', 'TR', 'Europe/Istanbul', gen_random_uuid())""")
                .update();
        seed();
        assertThat(count("warehouse")).isEqualTo(1);
        assertThat(count("staff_member")).isZero();
    }
}
