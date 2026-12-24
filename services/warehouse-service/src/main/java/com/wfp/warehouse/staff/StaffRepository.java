package com.wfp.warehouse.staff;

import com.wfp.warehouse.staff.dto.CreateStaffMemberRequest;
import com.wfp.warehouse.staff.dto.OwnWarehouseResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL of {@code staff_member}, {@code staff_membership} and {@code keycloak_sync_job}. */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StaffRepository {

    private static final String SELECT = """
            SELECT s.*, j.status AS sync_status, j.last_synced_at, j.last_error_code, j.last_error_message, j.attempts
            FROM staff_member s JOIN keycloak_sync_job j ON j.staff_member_id = s.id
            """;
    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "lastName", "s.last_name", "username", "s.username", "createdAt", "s.created_at", "id", "s.id");

    private final JdbcClient jdbc;

    /** Filters of the list; null or empty means "not filtered". */
    record Filter(Collection<StaffRole> roles, Collection<StaffStatus> statuses, UUID warehouseId, String q,
                  Collection<UUID> scope) {
    }

    /**
     * Serializes, until the end of the transaction, everything that takes a username or an e-mail address, so the
     * checks before the insert give the right error code.
     */
    void lockNames() {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('warehouse.staff_names'))").query(rs -> { });
    }

    boolean usernameExists(String username) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM staff_member WHERE username = ?)").param(username)
                .query(Boolean.class).single();
    }

    boolean emailExists(String email) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM staff_member WHERE email = ?)").param(email)
                .query(Boolean.class).single();
    }

    /** The member in {@code PROVISIONING}, its memberships and its sync job in {@code CREATE_PENDING}. */
    void insert(UUID id, CreateStaffMemberRequest request, UUID createdBy, Instant now) {
        jdbc.sql("""
                        INSERT INTO staff_member (id, username, first_name, last_name, email, role, status, created_at,
                            created_by, updated_at)
                        VALUES (:id, :username, :firstName, :lastName, :email, :role, 'PROVISIONING', :now, :by, :now)""")
                .param("id", id).param("username", request.username()).param("firstName", request.firstName())
                .param("lastName", request.lastName()).param("email", request.email())
                .param("role", request.role().name()).param("now", Timestamp.from(now)).param("by", createdBy).update();
        for (UUID warehouseId : request.warehouseIds()) {
            jdbc.sql("INSERT INTO staff_membership (staff_member_id, warehouse_id, created_at, created_by) "
                    + "VALUES (?, ?, ?, ?)").params(id, warehouseId, Timestamp.from(now), createdBy).update();
        }
        jdbc.sql("INSERT INTO keycloak_sync_job (staff_member_id, created_at, updated_at) VALUES (?, ?, ?)")
                .params(id, Timestamp.from(now), Timestamp.from(now)).update();
    }

    /** {@code PROVISIONING} to {@code ACTIVE} with the Keycloak user, and the sync job to {@code SYNCED}. */
    void activate(UUID id, UUID keycloakUserId, UUID updatedBy, Instant now) {
        int activated = jdbc.sql("""
                        UPDATE staff_member SET keycloak_user_id = :user, status = 'ACTIVE', activated_at = :now,
                            updated_at = :now, updated_by = :by, version = version + 1
                        WHERE id = :id AND status = 'PROVISIONING'""")
                .param("id", id).param("user", keycloakUserId).param("by", updatedBy)
                .param("now", Timestamp.from(now)).update();
        if (activated != 1) {
            throw new IllegalStateException("Staff member " + id + " is no longer PROVISIONING");
        }
        jdbc.sql("""
                        UPDATE keycloak_sync_job SET status = 'SYNCED', synced_revision = desired_revision, attempts = 0,
                            next_attempt_at = NULL, last_attempt_at = :now, last_error_code = NULL,
                            last_error_message = NULL, last_synced_at = :now, updated_at = :now
                        WHERE staff_member_id = :id""")
                .param("id", id).param("now", Timestamp.from(now)).update();
    }

    /** {@code message} must be free of passwords and tokens. */
    void recordFailure(UUID id, String code, String message, Instant now) {
        jdbc.sql("""
                        UPDATE keycloak_sync_job SET attempts = attempts + 1, last_attempt_at = :now,
                            last_error_code = :code, last_error_message = :message, updated_at = :now
                        WHERE staff_member_id = :id""")
                .param("id", id).param("code", code)
                .param("message", message.length() > 1000 ? message.substring(0, 1000) : message)
                .param("now", Timestamp.from(now)).update();
    }

    Optional<StaffRecord> findById(UUID id) {
        return single("s.id", id);
    }

    Optional<StaffRecord> findByKeycloakUserId(UUID keycloakUserId) {
        return single("s.keycloak_user_id", keycloakUserId);
    }

    private Optional<StaffRecord> single(String column, UUID value) {
        var found = jdbc.sql(SELECT + " WHERE " + column + " = ?").param(value)
                .query((rs, i) -> map(rs)).list();
        return withWarehouses(found).stream().findFirst();
    }

    Page<StaffRecord> find(Filter filter, Pageable page) {
        List<String> conditions = new ArrayList<>();
        Map<String, Object> params = new HashMap<>();
        if (filter.roles() != null && !filter.roles().isEmpty()) {
            conditions.add("s.role IN (:roles)");
            params.put("roles", filter.roles().stream().map(Enum::name).toList());
        }
        if (filter.statuses() != null && !filter.statuses().isEmpty()) {
            conditions.add("s.status IN (:statuses)");
            params.put("statuses", filter.statuses().stream().map(Enum::name).toList());
        }
        if (filter.warehouseId() != null) {
            conditions.add("EXISTS (SELECT 1 FROM staff_membership m WHERE m.staff_member_id = s.id "
                    + "AND m.warehouse_id = :warehouseId)");
            params.put("warehouseId", filter.warehouseId());
        }
        if (filter.scope() != null) {
            conditions.add("EXISTS (SELECT 1 FROM staff_membership m WHERE m.staff_member_id = s.id "
                    + "AND m.warehouse_id IN (:scope))");
            params.put("scope", filter.scope());
        }
        if (filter.q() != null && !filter.q().isBlank()) {
            // backslash is the default escape character of LIKE
            conditions.add("(s.username ILIKE :q OR s.first_name ILIKE :q OR s.last_name ILIKE :q "
                    + "OR s.email ILIKE :q)");
            params.put("q", "%" + filter.q().strip().replaceAll("([\\\\%_])", "\\\\$1") + "%");
        }
        String where = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        long total = jdbc.sql("SELECT count(*) FROM staff_member s" + where).params(params).query(Long.class).single();
        var found = jdbc.sql(SELECT + where + " ORDER BY " + orderBy(page.getSort()) + " LIMIT :limit OFFSET :offset")
                .params(params).param("limit", page.getPageSize()).param("offset", page.getOffset())
                .query((rs, i) -> map(rs)).list();
        return new PageImpl<>(withWarehouses(found), page, total);
    }

    /** The warehouses of one member, by code. */
    List<OwnWarehouseResponse> warehousesOf(UUID staffMemberId) {
        return jdbc.sql("""
                        SELECT w.id, w.code, w.name, w.active FROM staff_membership m
                        JOIN warehouse w ON w.id = m.warehouse_id
                        WHERE m.staff_member_id = ? ORDER BY w.code""")
                .param(staffMemberId)
                .query((rs, i) -> new OwnWarehouseResponse(rs.getObject("id", UUID.class), rs.getString("code"),
                        rs.getString("name"), rs.getBoolean("active")))
                .list();
    }

    /** Only whitelisted columns reach the SQL text. */
    private static String orderBy(Sort sort) {
        return String.join(", ", sort.stream()
                .map(order -> SORT_COLUMNS.get(order.getProperty()) + (order.isAscending() ? " ASC" : " DESC"))
                .toList());
    }

    private List<StaffRecord> withWarehouses(List<StaffRecord> records) {
        if (records.isEmpty()) {
            return records;
        }
        Map<UUID, List<UUID>> warehouses = new HashMap<>();
        jdbc.sql("SELECT staff_member_id, warehouse_id FROM staff_membership WHERE staff_member_id IN (:ids) "
                        + "ORDER BY warehouse_id")
                .param("ids", records.stream().map(StaffRecord::id).toList())
                .query(rs -> {
                    warehouses.computeIfAbsent(rs.getObject(1, UUID.class), id -> new ArrayList<>())
                            .add(rs.getObject(2, UUID.class));
                });
        return records.stream().map(r -> new StaffRecord(r.id(), r.keycloakUserId(), r.username(), r.firstName(),
                r.lastName(), r.email(), r.role(), r.status(), r.activatedAt(), r.deactivatedAt(), r.createdAt(),
                r.updatedAt(), r.version(), warehouses.getOrDefault(r.id(), List.of()), r.syncStatus(),
                r.lastSyncedAt(), r.lastErrorCode(), r.lastErrorMessage(), r.attempts())).toList();
    }

    private static StaffRecord map(ResultSet rs) throws SQLException {
        return new StaffRecord(rs.getObject("id", UUID.class), rs.getObject("keycloak_user_id", UUID.class),
                rs.getString("username"), rs.getString("first_name"), rs.getString("last_name"), rs.getString("email"),
                StaffRole.valueOf(rs.getString("role")), StaffStatus.valueOf(rs.getString("status")),
                instant(rs, "activated_at"), instant(rs, "deactivated_at"), instant(rs, "created_at"),
                instant(rs, "updated_at"), rs.getLong("version"), List.of(),
                KeycloakSyncStatus.valueOf(rs.getString("sync_status")), instant(rs, "last_synced_at"),
                rs.getString("last_error_code"), rs.getString("last_error_message"), rs.getInt("attempts"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
