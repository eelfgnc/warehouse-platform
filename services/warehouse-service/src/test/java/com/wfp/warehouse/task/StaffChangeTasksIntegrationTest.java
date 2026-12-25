package com.wfp.warehouse.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The staff-change triggers of UC-WAREHOUSE-012 (role), 013 (membership) and 014 (deactivate, reactivate) over the
 * staff API, and UC-WAREHOUSE-021 (which tasks each of them decides again).
 */
class StaffChangeTasksIntegrationTest extends TaskApiTestBase {

    @Autowired TaskAssignmentService assignment;
    @Autowired TaskLifecycleService lifecycle;
    @Autowired com.wfp.warehouse.warehouse.WarehouseService warehouses;
    @Autowired TransactionTemplate tx;

    /** The staff API only knows members with a sync job, as every real one has. */
    @Override
    protected UUID staff(String role, String status, UUID... memberOf) {
        UUID id = super.staff(role, status, memberOf);
        jdbc.sql("INSERT INTO keycloak_sync_job (staff_member_id) VALUES (?)").param(id).update();
        return id;
    }

    private int action(UUID member, String action) throws Exception {
        return send(admin(), "/api/v1/staff-members/" + member + "/" + action, null, null).status();
    }

    private int putJson(String url, String body) throws Exception {
        return mvc.perform(put(url).header(HttpHeaders.AUTHORIZATION, admin()).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andReturn().getResponse().getStatus();
    }

    private int replaceWarehouses(UUID member, UUID... ids) throws Exception {
        String list = Arrays.stream(ids).map(id -> "\"" + id + "\"").collect(Collectors.joining(","));
        return putJson("/api/v1/staff-members/" + member + "/warehouses",
                "{\"warehouseIds\":[" + list + "],\"version\":" + staffVersion(member) + "}");
    }

    private int changeRole(UUID member, String role) throws Exception {
        String username = jdbc.sql("SELECT username FROM staff_member WHERE id = ?").param(member)
                .query(String.class).single();
        return putJson("/api/v1/staff-members/" + member, "{\"firstName\":\"F\",\"lastName\":\"L\",\"email\":\""
                + username + "@example.com\",\"role\":\"" + role + "\",\"username\":\"" + username
                + "\",\"version\":" + staffVersion(member) + "}");
    }

    private long staffVersion(UUID member) {
        return jdbc.sql("SELECT version FROM staff_member WHERE id = ?").param(member).query(Long.class).single();
    }

    private List<String> reasonsOf(UUID task) {
        return jdbc.sql("SELECT reason FROM task_assignment WHERE task_id = ? ORDER BY changed_at, id").param(task)
                .query(String.class).list();
    }

    // UC-014 AC2, UC-021 AC5 and AC7: every ASSIGNED task moves or waits, IN_PROGRESS stays
    @Test
    void deactivation_movesTheNotStartedTasksInEveryWarehouse() throws Exception {
        UUID first = warehouse();
        UUID second = warehouse();
        UUID leaving = worker(first, second);
        UUID colleague = worker(first);
        UUID moved = task(first, "ASSIGNED", leaving);
        UUID waiting = task(second, "ASSIGNED", leaving);
        UUID started = task(first, "IN_PROGRESS", leaving);

        assertThat(action(leaving, "deactivate")).isEqualTo(200);

        assertThat(assigneeOf(moved)).isEqualTo(colleague);
        assertThat(reasonsOf(moved)).containsExactly("ASSIGNEE_DEACTIVATED");
        assertThat(eventsOf(moved).getFirst().path("data").path("reason").asString())
                .isEqualTo("ASSIGNEE_DEACTIVATED");
        assertThat(statusOf(waiting)).isEqualTo("UNASSIGNED");
        assertThat(typesOf(waiting)).containsExactly("TaskUnassigned");
        assertThat(eventsOf(waiting).getFirst().path("data").path("reason").asString())
                .isEqualTo("NO_AVAILABLE_WORKER");
        assertThat(assigneeOf(started)).isEqualTo(leaving);
        assertThat(typesOf(started)).isEmpty();
    }

    // UC-014 reactivate step 1, UC-021 AC: a linked worker who is back gets the waiting tasks of every warehouse
    @Test
    void reactivationOfAWorker_retriesTheUnassignedTasks() throws Exception {
        UUID first = warehouse();
        UUID second = warehouse();
        UUID back = staff("WAREHOUSE_WORKER", "INACTIVE", first, second);
        UUID one = task(first, "UNASSIGNED", null);
        UUID two = task(second, "UNASSIGNED", null);

        assertThat(action(back, "reactivate")).isEqualTo(200);

        for (UUID task : List.of(one, two)) {
            assertThat(assigneeOf(task)).isEqualTo(back);
            assertThat(reasonsOf(task)).containsExactly("WORKER_AVAILABLE");
            assertThat(typesOf(task)).containsExactly("TaskAssigned");
        }
    }

    // UC-014: a manager or a never linked member is no new candidate, so nothing is decided
    @Test
    void reactivationWithoutANewCandidate_decidesNothing() throws Exception {
        UUID warehouse = warehouse();
        UUID task = task(warehouse, "UNASSIGNED", null);
        worker(warehouse); // could take it: a retry would show
        UUID manager = staff("WAREHOUSE_MANAGER", "INACTIVE", warehouse);
        UUID unlinked = staff("WAREHOUSE_WORKER", "INACTIVE", warehouse);
        jdbc.sql("UPDATE staff_member SET keycloak_user_id = NULL WHERE id = ?").param(unlinked).update();

        assertThat(action(manager, "reactivate")).isEqualTo(200);
        assertThat(action(unlinked, "reactivate")).isEqualTo(200);

        assertThat(statusOf(task)).isEqualTo("UNASSIGNED");
        assertThat(historyRowsOf(task)).isZero();
    }

    // UC-013 AC1 to AC3: removed warehouses lose the member's ASSIGNED tasks, added ones are retried
    @Test
    void membershipChange_movesTheTasksOfRemovedAndRetriesAddedWarehouses() throws Exception {
        UUID removed = warehouse();
        UUID kept = warehouse();
        UUID added = warehouse();
        UUID member = worker(removed, kept);
        UUID colleague = worker(removed);
        UUID moved = task(removed, "ASSIGNED", member);
        UUID started = task(removed, "IN_PROGRESS", member);
        UUID stays = task(kept, "ASSIGNED", member);
        UUID waiting = task(added, "UNASSIGNED", null);

        assertThat(replaceWarehouses(member, kept, added)).isEqualTo(200);

        assertThat(assigneeOf(moved)).isEqualTo(colleague);
        assertThat(reasonsOf(moved)).containsExactly("MEMBERSHIP_CHANGED");
        assertThat(typesOf(moved)).containsExactly("TaskAssigned");
        assertThat(assigneeOf(started)).isEqualTo(member);
        assertThat(assigneeOf(stays)).isEqualTo(member);
        assertThat(historyRowsOf(stays)).isZero();
        assertThat(assigneeOf(waiting)).isEqualTo(member);
        assertThat(reasonsOf(waiting)).containsExactly("WORKER_AVAILABLE");
    }

    // UC-013 A3: without a candidate the task of a removed warehouse is unassigned
    @Test
    void membershipRemovalWithoutACandidate_leavesTheTaskUnassigned() throws Exception {
        UUID removed = warehouse();
        UUID kept = warehouse();
        UUID member = worker(removed, kept);
        UUID task = task(removed, "ASSIGNED", member);

        assertThat(replaceWarehouses(member, kept)).isEqualTo(200);

        assertThat(statusOf(task)).isEqualTo("UNASSIGNED");
        assertThat(typesOf(task)).containsExactly("TaskUnassigned");
    }

    // UC-012 AC3 and TL-16: Manager to Worker retries; UC-012 AC2: Worker to Manager keeps the tasks
    @Test
    void roleChange() throws Exception {
        UUID warehouse = warehouse();
        UUID member = staff("WAREHOUSE_MANAGER", "ACTIVE", warehouse);
        UUID task = task(warehouse, "UNASSIGNED", null);

        assertThat(changeRole(member, "WAREHOUSE_WORKER")).isEqualTo(200);
        assertThat(assigneeOf(task)).isEqualTo(member);
        assertThat(reasonsOf(task)).containsExactly("WORKER_AVAILABLE");

        worker(warehouse);
        assertThat(changeRole(member, "WAREHOUSE_MANAGER")).isEqualTo(200);
        assertThat(assigneeOf(task)).isEqualTo(member);
        assertThat(historyRowsOf(task)).isEqualTo(1);
    }

    // TL-16 and UC-012 step 6: only for an ACTIVE member
    @Test
    void roleChangeOfAnInactiveMember_decidesNothing() throws Exception {
        UUID warehouse = warehouse();
        UUID task = task(warehouse, "UNASSIGNED", null);
        worker(warehouse);
        UUID inactive = staff("WAREHOUSE_MANAGER", "INACTIVE", warehouse);

        assertThat(changeRole(inactive, "WAREHOUSE_WORKER")).isEqualTo(200);

        assertThat(statusOf(task)).isEqualTo("UNASSIGNED");
    }

    // the reason is asked again under the locks: a member who is back keeps the task
    @Test
    void aTriggerThatNoLongerApplies_movesNothing() {
        UUID warehouse = warehouse();
        UUID member = worker(warehouse);
        worker(warehouse);
        UUID task = task(warehouse, "ASSIGNED", member);

        assignment.reassignDeactivated(member);
        assignment.reassignRemoved(member, List.of(warehouse));

        assertThat(assigneeOf(task)).isEqualTo(member);
        assertThat(historyRowsOf(task)).isZero();
    }

    // UC-014 step 3 against the engine: a task it is giving to the member right now is moved too
    @Test
    void deactivationWhileTheEngineAssigns_movesTheNewTask() throws Exception {
        UUID warehouse = warehouse();
        UUID first = worker(warehouse);
        UUID second = worker(warehouse);
        assignedAt(second, warehouse, "2026-01-01T00:00:00Z");
        UUID source = UUID.randomUUID();

        assertThat(overlap(openTransaction("LOCK TABLE task IN SHARE MODE"), List.of(() -> {
            tx.executeWithoutResult(s -> {
                warehouses.lockForTasks(warehouse);
                lifecycle.create(TaskType.RECEIVING,
                        new SourceRef(SourceType.INBOUND_SHIPMENT, source, "IN-9", UUID.randomUUID(), warehouse),
                        UUID.randomUUID());
            });
            return 0;
        }, () -> action(first, "deactivate")))).containsExactly(0, 200);

        UUID task = jdbc.sql("SELECT id FROM task WHERE source_id = ?").param(source).query(UUID.class).single();
        assertThat(assigneeOf(task)).isEqualTo(second);
        assertThat(reasonsOf(task)).containsExactly("TASK_CREATED", "ASSIGNEE_DEACTIVATED");
    }
}
