package com.wfp.warehouse.staff;

import com.wfp.warehouse.staff.dto.CreateStaffMemberRequest;
import com.wfp.warehouse.staff.dto.OwnWarehouseResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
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

    /** The desired revision of a new record. */
    static final long FIRST_REVISION = 1;

    private static final String SELECT = """
            SELECT s.*, j.status AS sync_status, j.last_synced_at, j.last_error_code, j.last_error_message, j.attempts
            FROM staff_member s JOIN keycloak_sync_job j ON j.staff_member_id = s.id
            """;
    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "lastName", "s.last_name", "username", "s.username", "createdAt", "s.created_at", "id", "s.id");

    private final JdbcClient jdbc;

    /** Filters of the list; null or empty means "not filtered". */
    record Filter(Collection<StaffRole> roles, Collection<StaffStatus> statuses, UUID warehouseId, String q,
                  Collection<UUID> userIds, Collection<UUID> scope) {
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

    /**
     * The member in {@code PROVISIONING}, its memberships and its sync job in {@code CREATE_PENDING} with desired
     * revision {@link #FIRST_REVISION}. The job is leased until {@code leaseUntil}: the creation is running.
     */
    void insert(UUID id, CreateStaffMemberRequest request, UUID createdBy, Instant now, Instant leaseUntil) {
        jdbc.sql("""
                        INSERT INTO staff_member (id, username, first_name, last_name, email, role, status, created_at,
                            created_by, updated_at)
                        VALUES (:id, :username, :firstName, :lastName, :email, :role, 'PROVISIONING', :now, :by, :now)""")
                .param("id", id).param("username", request.username()).param("firstName", request.firstName())
                .param("lastName", request.lastName()).param("email", request.email())
                .param("role", request.role().name()).param("now", Timestamp.from(now)).param("by", createdBy).update();
        addMemberships(id, request.warehouseIds(), createdBy, now);
        jdbc.sql("INSERT INTO keycloak_sync_job (staff_member_id, lease_until, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?)")
                .params(id, Timestamp.from(leaseUntil), Timestamp.from(now), Timestamp.from(now)).update();
    }

    void addMemberships(UUID id, Collection<UUID> warehouseIds, UUID createdBy, Instant now) {
        for (UUID warehouseId : warehouseIds) {
            jdbc.sql("INSERT INTO staff_membership (staff_member_id, warehouse_id, created_at, created_by) "
                    + "VALUES (?, ?, ?, ?)").params(id, warehouseId, Timestamp.from(now), createdBy).update();
        }
    }

    void removeMemberships(UUID id, Collection<UUID> warehouseIds) {
        if (!warehouseIds.isEmpty()) {
            jdbc.sql("DELETE FROM staff_membership WHERE staff_member_id = :id AND warehouse_id IN (:warehouses)")
                    .param("id", id).param("warehouses", warehouseIds).update();
        }
    }

    /**
     * Leases the creation job of an unlinked member for a retry. The caller holds the lock of the member and has
     * checked that no lease is running. {@code last_attempt_at} is set here, which tells a retry from a first
     * creation (see {@link #retryRunning}).
     */
    void claimCreation(UUID id, Instant leaseUntil, Instant now) {
        jdbc.sql("""
                        UPDATE keycloak_sync_job SET lease_until = :lease, last_attempt_at = :now, updated_at = :now
                        WHERE staff_member_id = :id""")
                .param("id", id).param("lease", Timestamp.from(leaseUntil)).param("now", Timestamp.from(now)).update();
    }

    /**
     * Links the Keycloak user that a creation or its retry has made. The caller holds the lock of the member.
     * {@code revision} is the desired revision that was read before Keycloak was called. A member that is still
     * {@code PROVISIONING} becomes {@code ACTIVE}. Whatever was changed while Keycloak was called, a deactivation
     * during the first creation included, is left to the sync worker: the job stays {@code PENDING} and due.
     */
    void activate(UUID id, UUID keycloakUserId, long revision, UUID updatedBy, Instant now) {
        int linked = jdbc.sql("""
                        UPDATE staff_member SET keycloak_user_id = :user,
                            status = CASE WHEN status = 'PROVISIONING' THEN 'ACTIVE' ELSE status END,
                            activated_at = :now, updated_at = :now, updated_by = :by, version = version + 1
                        WHERE id = :id AND keycloak_user_id IS NULL""")
                .param("id", id).param("user", keycloakUserId).param("by", updatedBy)
                .param("now", Timestamp.from(now)).update();
        if (linked != 1) {
            throw new IllegalStateException("Staff member " + id + " is already linked");
        }
        // the Keycloak user was written enabled and with the data of that revision
        jdbc.sql("""
                        UPDATE keycloak_sync_job j SET
                            desired_revision = CASE WHEN s.status = 'INACTIVE' THEN j.desired_revision + 1
                                                    ELSE j.desired_revision END,
                            synced_revision = :revision,
                            status = CASE WHEN s.status = 'ACTIVE' AND j.desired_revision = :revision THEN 'SYNCED'
                                          ELSE 'PENDING' END,
                            next_attempt_at = CASE WHEN s.status = 'ACTIVE' AND j.desired_revision = :revision THEN NULL
                                                   ELSE CAST(:now AS timestamptz) END,
                            attempts = 0, lease_until = NULL, last_attempt_at = :now, last_error_code = NULL,
                            last_error_message = NULL, last_synced_at = :now, updated_at = :now
                        FROM staff_member s
                        WHERE s.id = j.staff_member_id AND j.staff_member_id = :id""")
                .param("id", id).param("revision", revision).param("now", Timestamp.from(now)).update();
    }

    /**
     * Ends a failed creation or retry, unless another one has taken the lease over meanwhile. {@code message} must
     * be free of passwords and tokens.
     */
    void recordFailure(UUID id, Instant leaseUntil, String code, String message, Instant now) {
        jdbc.sql("""
                        UPDATE keycloak_sync_job SET attempts = attempts + 1, last_attempt_at = :now,
                            last_error_code = :code, last_error_message = :message, lease_until = NULL,
                            updated_at = :now
                        WHERE staff_member_id = :id AND lease_until = :lease""")
                .param("id", id).param("code", code).param("message", truncated(message))
                .param("lease", Timestamp.from(leaseUntil)).param("now", Timestamp.from(now)).update();
    }

    private static String truncated(String message) {
        return message.length() > 1000 ? message.substring(0, 1000) : message;
    }

    /** Locks the member until the end of the transaction; every change of the member takes this lock first. */
    boolean lock(UUID id) {
        return !jdbc.sql("SELECT id FROM staff_member WHERE id = ? FOR UPDATE").param(id).query(UUID.class)
                .list().isEmpty();
    }

    /** True while a retry of the creation talks to Keycloak; a first creation has no attempt recorded yet. */
    boolean retryRunning(UUID id, Instant now) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM keycloak_sync_job WHERE staff_member_id = ? "
                        + "AND status = 'CREATE_PENDING' AND lease_until > ? AND last_attempt_at IS NOT NULL)")
                .params(id, Timestamp.from(now)).query(Boolean.class).single();
    }

    /** True while a creation of this member, or its retry, talks to Keycloak. */
    boolean creationRunning(UUID id, Instant now) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM keycloak_sync_job WHERE staff_member_id = ? "
                        + "AND status = 'CREATE_PENDING' AND lease_until > ?)")
                .params(id, Timestamp.from(now)).query(Boolean.class).single();
    }

    void update(UUID id, String username, String firstName, String lastName, String email, StaffRole role,
                UUID updatedBy, Instant now) {
        jdbc.sql("""
                        UPDATE staff_member SET username = :username, first_name = :firstName, last_name = :lastName,
                            email = :email, role = :role, updated_at = :now, updated_by = :by, version = version + 1
                        WHERE id = :id""")
                .param("id", id).param("username", username).param("firstName", firstName)
                .param("lastName", lastName).param("email", email).param("role", role.name())
                .param("by", updatedBy).param("now", Timestamp.from(now)).update();
    }

    /** Marks a change of the aggregate that is not a column of the member (memberships). */
    void touch(UUID id, UUID updatedBy, Instant now) {
        jdbc.sql("UPDATE staff_member SET updated_at = ?, updated_by = ?, version = version + 1 WHERE id = ?")
                .params(Timestamp.from(now), updatedBy, id).update();
    }

    void deactivate(UUID id, UUID by, Instant now) {
        jdbc.sql("""
                        UPDATE staff_member SET status = 'INACTIVE', deactivated_at = :now, deactivated_by = :by,
                            updated_at = :now, updated_by = :by, version = version + 1
                        WHERE id = :id""")
                .param("id", id).param("by", by).param("now", Timestamp.from(now)).update();
    }

    void reactivate(UUID id, StaffStatus status, UUID by, Instant now) {
        jdbc.sql("""
                        UPDATE staff_member SET status = :status, deactivated_at = NULL, deactivated_by = NULL,
                            updated_at = :now, updated_by = :by, version = version + 1
                        WHERE id = :id""")
                .param("id", id).param("status", status.name()).param("by", by)
                .param("now", Timestamp.from(now)).update();
    }

    /**
     * The desired state changed (same transaction as the change). A {@code SYNCED} or {@code FAILED} job becomes due
     * with fresh attempts; a {@code CREATE_PENDING} one only counts the revision. A {@code PENDING} job keeps its
     * backoff, unless {@code urgent} (access was taken away or given back). A running lease is never touched.
     */
    void queueSync(UUID id, boolean urgent, Instant now) {
        jdbc.sql("""
                        UPDATE keycloak_sync_job SET desired_revision = desired_revision + 1, updated_at = :now,
                            status = CASE WHEN status IN ('SYNCED', 'FAILED') THEN 'PENDING' ELSE status END,
                            attempts = CASE WHEN status IN ('SYNCED', 'FAILED') OR (status = 'PENDING' AND :urgent)
                                            THEN 0 ELSE attempts END,
                            next_attempt_at = CASE WHEN status IN ('SYNCED', 'FAILED')
                                                        OR (status = 'PENDING' AND :urgent)
                                                   THEN CAST(:now AS timestamptz) ELSE next_attempt_at END
                        WHERE staff_member_id = :id""")
                .param("id", id).param("urgent", urgent).param("now", Timestamp.from(now)).update();
    }

    /**
     * The Admin's retry of a linked member (UC-WAREHOUSE-016): the job is due now with fresh attempts. A
     * {@code SYNCED} one gets a new revision, so the whole desired state is pushed again. A running lease is never
     * touched.
     */
    void requeueSync(UUID id, Instant now) {
        jdbc.sql("""
                        UPDATE keycloak_sync_job SET status = 'PENDING', attempts = 0, next_attempt_at = :now,
                            desired_revision = desired_revision + CASE WHEN status = 'SYNCED' THEN 1 ELSE 0 END,
                            updated_at = :now
                        WHERE staff_member_id = :id""")
                .param("id", id).param("now", Timestamp.from(now)).update();
    }

    /**
     * Leases the next due job of a linked member until {@code leaseUntil}. Instances skip each other's rows, and a
     * leased job is not claimed again before the lease ends.
     */
    Optional<UUID> claimDueJob(Instant now, Instant leaseUntil) {
        return jdbc.sql("""
                        UPDATE keycloak_sync_job SET lease_until = :lease, updated_at = :now
                        WHERE staff_member_id = (
                            SELECT j.staff_member_id FROM keycloak_sync_job j
                            JOIN staff_member s ON s.id = j.staff_member_id
                            WHERE j.status = 'PENDING' AND s.keycloak_user_id IS NOT NULL
                                AND (j.next_attempt_at IS NULL OR j.next_attempt_at <= :now)
                                AND (j.lease_until IS NULL OR j.lease_until < :now)
                            ORDER BY j.next_attempt_at, j.staff_member_id
                            LIMIT 1
                            FOR UPDATE OF j SKIP LOCKED)
                        RETURNING staff_member_id""")
                .param("now", Timestamp.from(now)).param("lease", Timestamp.from(leaseUntil))
                .query(UUID.class).optional();
    }

    long desiredRevision(UUID id) {
        return jdbc.sql("SELECT desired_revision FROM keycloak_sync_job WHERE staff_member_id = ?").param(id)
                .query(Long.class).single();
    }

    /** The job row, locked. {@code leaseUntil} may be null. */
    record SyncJob(long desiredRevision, int attempts, Instant leaseUntil) {
    }

    Optional<SyncJob> lockJob(UUID id) {
        return jdbc.sql("SELECT desired_revision, attempts, lease_until FROM keycloak_sync_job "
                        + "WHERE staff_member_id = ? FOR UPDATE")
                .param(id)
                .query((rs, i) -> new SyncJob(rs.getLong("desired_revision"), rs.getInt("attempts"),
                        instant(rs, "lease_until")))
                .optional();
    }

    /** A push of {@code revision} succeeded. A newer revision keeps the job {@code PENDING} and due. */
    void recordSynced(UUID id, long revision, Instant now) {
        jdbc.sql("""
                        UPDATE keycloak_sync_job SET synced_revision = :revision, attempts = 0,
                            status = CASE WHEN desired_revision = :revision THEN 'SYNCED' ELSE 'PENDING' END,
                            next_attempt_at = CASE WHEN desired_revision = :revision THEN NULL
                                                   ELSE CAST(:now AS timestamptz) END,
                            lease_until = NULL, last_attempt_at = :now, last_synced_at = :now,
                            last_error_code = NULL, last_error_message = NULL, updated_at = :now
                        WHERE staff_member_id = :id""")
                .param("id", id).param("revision", revision).param("now", Timestamp.from(now)).update();
    }

    /** A push failed; {@code nextAttemptAt} is null exactly for {@code FAILED}. */
    void recordSyncFailure(UUID id, KeycloakSyncStatus status, int attempts, Instant nextAttemptAt, String code,
                           String message, Instant now) {
        jdbc.sql("""
                        UPDATE keycloak_sync_job SET status = :status, attempts = :attempts,
                            next_attempt_at = CAST(:next AS timestamptz), lease_until = NULL, last_attempt_at = :now,
                            last_error_code = :code, last_error_message = :message, updated_at = :now
                        WHERE staff_member_id = :id""")
                .param("id", id).param("status", status.name()).param("attempts", attempts)
                .param("next", nextAttemptAt == null ? null : Timestamp.from(nextAttemptAt), Types.TIMESTAMP)
                .param("code", code).param("message", truncated(message)).param("now", Timestamp.from(now)).update();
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
        if (filter.userIds() != null && !filter.userIds().isEmpty()) {
            conditions.add("s.keycloak_user_id IN (:userIds)");
            params.put("userIds", filter.userIds());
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
