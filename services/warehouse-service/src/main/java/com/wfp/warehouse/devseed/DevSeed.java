package com.wfp.warehouse.devseed;

import com.wfp.warehouse.common.security.CurrentUserAuthentication;
import com.wfp.warehouse.common.security.JwtAuthConverter;
import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.location.LocationService;
import com.wfp.warehouse.location.LocationType;
import com.wfp.warehouse.location.dto.CreateLocationRequest;
import com.wfp.warehouse.warehouse.Address;
import com.wfp.warehouse.warehouse.WarehouseService;
import com.wfp.warehouse.warehouse.dto.CreateWarehouseRequest;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Local development only: the default warehouse, some locations and the sample staff of the realm export. The IDs are
 * those of infra/README.md. The warehouse and the locations are created by the domain services in the name of the
 * sample admin, so other services get the normal events. Keycloak is not called: its users already exist.
 */
@Component
@Profile("dev")
class DevSeed implements ApplicationRunner {

    static final UUID WAREHOUSE = UUID.fromString("00000000-0000-7000-8000-000000000101");
    static final UUID ADMIN_USER = UUID.fromString("00000000-0000-7000-8000-000000000202");
    static final UUID MANAGER_USER = UUID.fromString("00000000-0000-7000-8000-000000000203");
    static final UUID WORKER_USER = UUID.fromString("00000000-0000-7000-8000-000000000204");
    static final UUID MANAGER = UUID.fromString("00000000-0000-7000-8000-000000000301");
    static final UUID WORKER = UUID.fromString("00000000-0000-7000-8000-000000000302");

    private static final Logger log = LoggerFactory.getLogger(DevSeed.class);

    private final WarehouseService warehouses;
    private final LocationService locations;
    private final JdbcClient jdbc;

    DevSeed(WarehouseService warehouses, LocationService locations, JdbcClient jdbc) {
        this.warehouses = warehouses;
        this.locations = locations;
        this.jdbc = jdbc;
    }

    /** All or nothing, and only in a database without any warehouse, so it never touches data created by hand. */
    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        // a second instance that starts at the same time waits here and then finds the data
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('warehouse.dev-seed'))").query(rs -> { });
        if (jdbc.sql("SELECT EXISTS (SELECT 1 FROM warehouse)").query(Boolean.class).single()) {
            return;
        }
        var admin = sampleAdmin();
        SecurityContextHolder.getContext().setAuthentication(admin);
        try {
            var user = admin.currentUser();
            warehouses.create(user, WAREHOUSE, new CreateWarehouseRequest("WH1", "Sample Warehouse",
                    new Address("Sample Street 10", null, "Berlin", "10115", null, "DE"), "Europe/Berlin", null));
            location(admin, "RCV-01", LocationType.RECEIVING);
            for (int i = 1; i <= 5; i++) {
                location(admin, "A-01-0" + i, LocationType.STORAGE);
            }
            location(admin, "Q-01", LocationType.QUARANTINE);
            location(admin, "PCK-01", LocationType.PACKING);
            location(admin, "SHP-01", LocationType.SHIPPING);
        } finally {
            SecurityContextHolder.clearContext();
        }
        staff(MANAGER, MANAGER_USER, "manager@example.test", "Manager", Roles.WAREHOUSE_MANAGER);
        staff(WORKER, WORKER_USER, "worker@example.test", "Worker", Roles.WAREHOUSE_WORKER);
        log.info("Created the sample warehouse {} with locations and staff", WAREHOUSE);
    }

    private void location(CurrentUserAuthentication admin, String code, LocationType type) {
        locations.create(admin.currentUser(), new CreateLocationRequest(WAREHOUSE, code, type));
    }

    private void staff(UUID id, UUID keycloakUser, String email, String lastName, String role) {
        jdbc.sql("""
                INSERT INTO staff_member (id, keycloak_user_id, username, first_name, last_name, email, role, status,
                    activated_at, created_by)
                VALUES (:id, :user, :email, 'Sample', :lastName, :email, :role, 'ACTIVE', now(), :admin)""")
                .param("id", id).param("user", keycloakUser).param("email", email).param("lastName", lastName)
                .param("role", role).param("admin", ADMIN_USER).update();
        jdbc.sql("INSERT INTO staff_membership (staff_member_id, warehouse_id, created_by) VALUES (?, ?, ?)")
                .params(id, WAREHOUSE, ADMIN_USER).update();
        jdbc.sql("INSERT INTO keycloak_sync_job (staff_member_id, status, synced_revision, last_synced_at) "
                + "VALUES (?, 'SYNCED', 1, now())").params(id).update();
    }

    /** Lives only in this thread. It is not a token that any service would accept. */
    private static CurrentUserAuthentication sampleAdmin() {
        Jwt jwt = Jwt.withTokenValue("dev-seed").header("alg", "none").subject(ADMIN_USER.toString())
                .claim("roles", List.of(Roles.ADMIN)).build();
        return (CurrentUserAuthentication) new JwtAuthConverter().convert(jwt);
    }
}
