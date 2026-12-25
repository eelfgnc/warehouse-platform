package com.wfp.warehouse.task;

import com.wfp.warehouse.common.util.Ids;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL of the assignment decision and of {@code task_assignment}. */
@Repository
@RequiredArgsConstructor
class AssignmentRepository {

    private static final String CANDIDATES = """
            SELECT s.id, s.keycloak_user_id,
                (SELECT count(*) FROM task t WHERE t.assignee_staff_member_id = s.id
                    AND t.status IN ('ASSIGNED', 'IN_PROGRESS')) AS open_tasks,
                (SELECT max(a.changed_at) FROM task_assignment a WHERE a.to_staff_member_id = s.id) AS last_assigned_at
            FROM staff_member s
            JOIN staff_membership m ON m.staff_member_id = s.id AND m.warehouse_id = :warehouse
            WHERE s.role = 'WAREHOUSE_WORKER' AND s.status = 'ACTIVE'
                AND NOT EXISTS (SELECT 1 FROM staff_absence b WHERE b.staff_member_id = s.id
                    AND b.from_date <= :today AND b.to_date >= :today)
            """;

    private final JdbcClient jdbc;

    /**
     * Serializes every automatic decision until the end of the transaction, so two decisions never pick the
     * "least loaded" worker from the same counts. Lock order: see {@link TaskAssignmentService}.
     */
    void lockDecisions() {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('warehouse.task_assignment'))").query(rs -> { });
    }

    /** {@code excluded}: the person the task is taken from, or null. */
    List<AssignmentRule.Candidate> candidates(UUID warehouseId, LocalDate today, UUID excluded) {
        return jdbc.sql(CANDIDATES + " AND s.id IS DISTINCT FROM CAST(:excluded AS uuid)")
                .param("warehouse", warehouseId).param("today", today).param("excluded", excluded, Types.OTHER)
                .query((rs, i) -> {
                    Timestamp last = rs.getTimestamp("last_assigned_at");
                    return new AssignmentRule.Candidate(rs.getObject("id", UUID.class),
                            rs.getObject("keycloak_user_id", UUID.class), rs.getLong("open_tasks"),
                            last == null ? null : last.toInstant());
                })
                .list();
    }

    /**
     * Locks the chosen member until the end of the transaction and then asks again: a deactivation or a change of
     * role or membership that was committed meanwhile is seen, and one that comes later waits for the assignment.
     */
    boolean lockIfStillCandidate(UUID staffMemberId, UUID warehouseId, LocalDate today) {
        jdbc.sql("SELECT id FROM staff_member WHERE id = ? FOR SHARE").param(staffMemberId).query(UUID.class).list();
        return !jdbc.sql(CANDIDATES + " AND s.id = :id")
                .param("warehouse", warehouseId).param("today", today).param("id", staffMemberId)
                .query((rs, i) -> rs.getObject("id", UUID.class)).list().isEmpty();
    }

    /** Locks the member until the end of the transaction, then tells whether an absence covers the day. */
    boolean lockAndCheckAbsent(UUID staffMemberId, LocalDate day) {
        jdbc.sql("SELECT id FROM staff_member WHERE id = ? FOR SHARE").param(staffMemberId).query(UUID.class).list();
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM staff_absence WHERE staff_member_id = ? "
                        + "AND from_date <= ? AND to_date >= ?)")
                .params(staffMemberId, day, day).query(Boolean.class).single();
    }

    record AssignedTask(UUID taskId, UUID staffMemberId) {
    }

    /**
     * The {@code ASSIGNED} tasks of a warehouse whose assignee is absent on the day, inactive or no member of the
     * warehouse, oldest first.
     */
    List<AssignedTask> assignedToUnavailable(UUID warehouseId, LocalDate day) {
        return jdbc.sql("""
                        SELECT t.id, t.assignee_staff_member_id FROM task t
                        JOIN staff_member s ON s.id = t.assignee_staff_member_id
                        WHERE t.warehouse_id = :warehouse AND t.status = 'ASSIGNED'
                            AND (s.status = 'INACTIVE'
                                OR NOT EXISTS (SELECT 1 FROM staff_membership m
                                    WHERE m.staff_member_id = s.id AND m.warehouse_id = t.warehouse_id)
                                OR EXISTS (SELECT 1 FROM staff_absence b WHERE b.staff_member_id = s.id
                                    AND b.from_date <= :day AND b.to_date >= :day))
                        ORDER BY t.created_at, t.id""")
                .param("warehouse", warehouseId).param("day", day)
                .query((rs, i) -> new AssignedTask(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)))
                .list();
    }

    /** Locks the member until the end of the transaction, then tells whether they are inactive. */
    boolean lockAndCheckInactive(UUID staffMemberId) {
        return "INACTIVE".equals(jdbc.sql("SELECT status FROM staff_member WHERE id = ? FOR SHARE")
                .param(staffMemberId).query(String.class).single());
    }

    /** Locks the member until the end of the transaction, then tells whether they are outside the warehouse. */
    boolean lockAndCheckNotMember(UUID staffMemberId, UUID warehouseId) {
        jdbc.sql("SELECT id FROM staff_member WHERE id = ? FOR SHARE").param(staffMemberId).query(UUID.class).list();
        return jdbc.sql("SELECT NOT EXISTS (SELECT 1 FROM staff_membership WHERE staff_member_id = ? "
                        + "AND warehouse_id = ?)")
                .params(staffMemberId, warehouseId).query(Boolean.class).single();
    }

    Optional<UUID> userIdOf(UUID staffMemberId) {
        return jdbc.sql("SELECT keycloak_user_id FROM staff_member WHERE id = ?").param(staffMemberId)
                .query(UUID.class).optional();
    }

    /** History row of an automatic change ({@code changed_by_user_id} is NULL = system). */
    void insertHistory(UUID taskId, UUID from, UUID to, AssignmentReason reason, Instant at) {
        insertHistory(taskId, from, to, reason, null, at);
    }

    void insertHistory(UUID taskId, UUID from, UUID to, AssignmentReason reason, UUID changedBy, Instant at) {
        jdbc.sql("""
                        INSERT INTO task_assignment (id, task_id, from_staff_member_id, to_staff_member_id, reason,
                            changed_by_user_id, changed_at)
                        VALUES (:id, :task, CAST(:from AS uuid), CAST(:to AS uuid), :reason, CAST(:by AS uuid), :at)""")
                .param("id", Ids.newId()).param("task", taskId).param("from", from, Types.OTHER)
                .param("to", to, Types.OTHER).param("reason", reason.name()).param("by", changedBy, Types.OTHER)
                .param("at", Timestamp.from(at)).update();
    }
}
