package com.wfp.warehouse.task;

import static org.awaitility.Awaitility.await;

import com.wfp.warehouse.common.util.Ids;
import com.wfp.warehouse.support.IntegrationTestBase;
import java.sql.Connection;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Warehouses, staff and tasks written straight into the database, and helpers for real parallel transactions. */
public abstract class TaskTestBase extends IntegrationTestBase {

    @Autowired protected JdbcClient jdbc;
    @Autowired protected JsonMapper json;
    @Autowired protected DataSource dataSource;

    @BeforeEach
    @AfterEach
    void emptyDatabase() {
        // as the owner: the application may not delete the task history
        executeAsOwner("TRUNCATE task_assignment, task, task_source_context, start_of_day_run, staff_absence, keycloak_sync_job, "
                + "staff_membership, staff_member, location, warehouse");
    }

    protected UUID warehouse() {
        return warehouse("UTC", true);
    }

    protected UUID warehouse(String timeZone, boolean active) {
        UUID id = Ids.newId();
        jdbc.sql("""
                        INSERT INTO warehouse (id, code, name, address_line1, address_city, address_country, time_zone,
                            active, deactivated_at, created_by)
                        VALUES (:id, :code, 'W', 'Street 1', 'Town', 'TR', :zone, :active,
                            CASE WHEN :active THEN NULL ELSE now() END, :by)""")
                .param("id", id).param("code", "W-" + id.toString().substring(24).toUpperCase())
                .param("zone", timeZone).param("active", active).param("by", UUID.randomUUID()).update();
        return id;
    }

    protected UUID worker(UUID... warehouses) {
        return staff("WAREHOUSE_WORKER", "ACTIVE", warehouses);
    }

    protected UUID staff(String role, String status, UUID... warehouses) {
        UUID id = Ids.newId();
        String name = "u" + id.toString().replace("-", "");
        jdbc.sql("""
                        INSERT INTO staff_member (id, keycloak_user_id, username, first_name, last_name, email, role,
                            status, created_by)
                        VALUES (?, ?, ?, 'F', 'L', ?, ?, ?, ?)""")
                .params(id, UUID.randomUUID(), name, name + "@example.com", role, status, UUID.randomUUID()).update();
        for (UUID warehouse : warehouses) {
            jdbc.sql("INSERT INTO staff_membership (staff_member_id, warehouse_id, created_by) VALUES (?, ?, ?)")
                    .params(id, warehouse, UUID.randomUUID()).update();
        }
        return id;
    }

    protected UUID userOf(UUID staffMemberId) {
        return jdbc.sql("SELECT keycloak_user_id FROM staff_member WHERE id = ?").param(staffMemberId)
                .query(UUID.class).single();
    }

    protected void absent(UUID staffMemberId, LocalDate from, LocalDate to) {
        jdbc.sql("INSERT INTO staff_absence (id, staff_member_id, from_date, to_date, created_by) "
                + "VALUES (?, ?, ?, ?, ?)").params(Ids.newId(), staffMemberId, from, to, UUID.randomUUID()).update();
    }

    /** A task of its own source; {@code assignee} is required for every status but {@code UNASSIGNED}. */
    protected UUID task(UUID warehouse, String status, UUID assignee) {
        UUID id = Ids.newId();
        jdbc.sql("""
                        INSERT INTO task (id, type, warehouse_id, seller_id, source_type, source_id, source_number,
                            status, assignee_staff_member_id, assigned_at, started_at, started_by_staff_member_id,
                            completed_at, created_from_event_id)
                        VALUES (:id, 'RECEIVING', :warehouse, :seller, 'INBOUND_SHIPMENT', :source, 'IN-1', :status,
                            CAST(:assignee AS uuid),
                            CASE WHEN CAST(:assignee AS uuid) IS NULL THEN NULL ELSE now() END,
                            CASE WHEN :status = 'IN_PROGRESS' THEN now() END,
                            CASE WHEN :status = 'IN_PROGRESS' THEN CAST(:assignee AS uuid) END,
                            CASE WHEN :status = 'COMPLETED' THEN now() END, :event)""")
                .param("id", id).param("warehouse", warehouse).param("seller", UUID.randomUUID())
                .param("source", UUID.randomUUID()).param("status", status)
                .param("assignee", assignee == null ? null : assignee.toString()).param("event", UUID.randomUUID())
                .update();
        return id;
    }

    protected void assignedAt(UUID staffMemberId, UUID warehouse, String instant) {
        UUID task = task(warehouse, "COMPLETED", staffMemberId);
        jdbc.sql("INSERT INTO task_assignment (id, task_id, to_staff_member_id, reason, changed_at) "
                        + "VALUES (?, ?, ?, 'TASK_CREATED', CAST(? AS timestamptz))")
                .params(Ids.newId(), task, staffMemberId, instant).update();
    }

    protected UUID assigneeOf(UUID task) {
        return jdbc.sql("SELECT assignee_staff_member_id FROM task WHERE id = ?").param(task)
                .query((rs, i) -> java.util.Optional.ofNullable(rs.getObject(1, UUID.class))).single().orElse(null);
    }

    protected String statusOf(UUID task) {
        return jdbc.sql("SELECT status FROM task WHERE id = ?").param(task).query(String.class).single();
    }

    /** The published envelopes of a task, oldest first. */
    protected List<JsonNode> eventsOf(UUID task) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE topic = 'warehouse.task.events' "
                        + "AND message_key = ? ORDER BY seq")
                .param(task.toString()).query(String.class).list().stream().map(json::readTree).toList();
    }

    protected List<String> typesOf(UUID task) {
        return eventsOf(task).stream()
                .map(e -> e.path("type").asString().replace("warehouse.", "").replace(".v1", "")).toList();
    }

    /** A transaction of the test's own that holds what {@code sql} locks or changes until it commits. */
    protected Connection openTransaction(String sql) throws Exception {
        Connection connection = dataSource.getConnection();
        connection.setAutoCommit(false);
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
        return connection;
    }

    protected Connection holdDecisionLock() throws Exception {
        return openTransaction("SELECT pg_advisory_xact_lock(hashtext('warehouse.task_assignment'))");
    }

    protected void awaitBlockedTransactions(int count) {
        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.sql("SELECT count(*) FROM pg_locks WHERE NOT granted")
                .query(Integer.class).single() >= count);
    }

    /**
     * Starts the calls one after the other while {@code blocker} holds its locks, each after the previous one is
     * waiting, then commits the blocker: all calls overlap in real transactions, in a known order.
     */
    protected <T> List<T> overlap(Connection blocker, List<Callable<T>> calls) throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor(); blocker) {
            List<Future<T>> futures = new ArrayList<>();
            try {
                for (Callable<T> call : calls) {
                    futures.add(executor.submit(call));
                    awaitBlockedTransactions(futures.size());
                }
            } finally {
                blocker.commit();
            }
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(30, java.util.concurrent.TimeUnit.SECONDS));
            }
            return results;
        }
    }
}
