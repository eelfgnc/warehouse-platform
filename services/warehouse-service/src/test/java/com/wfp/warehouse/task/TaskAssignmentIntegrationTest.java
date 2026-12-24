package com.wfp.warehouse.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.common.util.Ids;
import com.wfp.warehouse.support.TestTokens;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/** UC-WAREHOUSE-021 (assignment) and UC-WAREHOUSE-004 step 3, against PostgreSQL. */
class TaskAssignmentIntegrationTest extends TaskTestBase {

    @Autowired TaskLifecycleService lifecycle;
    @Autowired TaskAssignmentService assignment;
    @Autowired TransactionTemplate tx;
    @Autowired MockMvc mvc;

    private UUID newTask(UUID warehouse) {
        var source = new SourceRef(SourceType.INBOUND_SHIPMENT, UUID.randomUUID(), "IN-7", UUID.randomUUID(),
                warehouse);
        tx.executeWithoutResult(s -> lifecycle.create(TaskType.RECEIVING, source, Ids.newId()));
        return jdbc.sql("SELECT id FROM task WHERE source_id = ?").param(source.id()).query(UUID.class).single();
    }

    @Test
    void ac021_1_theCountIsAcrossAllWarehousesOfAWorker() {
        UUID here = warehouse();
        UUID elsewhere = warehouse();
        UUID a = worker(here, elsewhere);
        UUID b = worker(here);
        task(here, "ASSIGNED", a);
        task(elsewhere, "IN_PROGRESS", a);
        task(here, "ASSIGNED", b);

        UUID task = newTask(here);

        assertThat(assigneeOf(task)).isEqualTo(b);
        assertThat(statusOf(task)).isEqualTo("ASSIGNED");
        assertThat(typesOf(task)).containsExactly("TaskCreated");
        var data = eventsOf(task).getFirst().path("data");
        assertThat(data.path("status").asString()).isEqualTo("ASSIGNED");
        assertThat(data.path("assigneeStaffMemberId").asString()).isEqualTo(b.toString());
        assertThat(data.path("assigneeUserId").asString()).isEqualTo(userOf(b).toString());
        assertThat(jdbc.sql("SELECT reason || ':' || to_staff_member_id || ':' || (changed_by_user_id IS NULL) "
                + "FROM task_assignment WHERE task_id = ?").param(task).query(String.class).list())
                .containsExactly("TASK_CREATED:" + b + ":true");
    }

    @Test
    void ac021_2_equalCounts_theOlderLastAssignmentWins_andNeverAssignedBeatsBoth() {
        UUID warehouse = warehouse();
        UUID recent = worker(warehouse);
        UUID older = worker(warehouse);
        assignedAt(recent, warehouse, "2026-03-02T08:00:00Z");
        assignedAt(older, warehouse, "2026-03-01T08:00:00Z");

        assertThat(assigneeOf(newTask(warehouse))).isEqualTo(older);

        UUID never = worker(warehouse);
        assertThat(assigneeOf(newTask(warehouse))).isEqualTo(never);
    }

    @Test
    void ac021_3_absenceIsJudgedOnTheLocalDateOfTheTaskWarehouse() {
        // 26 hours apart: their dates always differ by at least one day
        for (String zone : List.of("Etc/GMT-14", "Etc/GMT+12")) {
            emptyDatabase();
            UUID warehouse = warehouse(zone, true);
            LocalDate today = LocalDate.now(ZoneId.of(zone));
            UUID absentToday = worker(warehouse);
            UUID absentOtherDays = worker(warehouse);
            absent(absentToday, today, today);
            absent(absentOtherDays, today.minusDays(3), today.minusDays(1));
            absent(absentOtherDays, today.plusDays(1), today.plusDays(3));
            task(warehouse, "ASSIGNED", absentOtherDays);

            assertThat(assigneeOf(newTask(warehouse))).as(zone).isEqualTo(absentOtherDays);
        }
    }

    @Test
    void ac021_4_managersInactiveStaffAndOtherWarehousesAreNeverChosen() {
        UUID warehouse = warehouse();
        staff("WAREHOUSE_MANAGER", "ACTIVE", warehouse);
        staff("WAREHOUSE_WORKER", "INACTIVE", warehouse);
        staff("WAREHOUSE_WORKER", "PROVISIONING", warehouse);
        worker(warehouse());

        UUID task = newTask(warehouse);

        // ac021_5: created UNASSIGNED, without history, announced as such
        assertThat(statusOf(task)).isEqualTo("UNASSIGNED");
        assertThat(assigneeOf(task)).isNull();
        var created = eventsOf(task).getFirst();
        assertThat(created.path("type").asString()).isEqualTo("warehouse.TaskCreated.v1");
        assertThat(created.path("data").path("status").asString()).isEqualTo("UNASSIGNED");
        assertThat(created.path("data").has("assigneeUserId")).isFalse();
        assertThat(jdbc.sql("SELECT count(*) FROM task_assignment").query(Integer.class).single()).isZero();
    }

    @Test
    void ac021_5_aTaskThatLosesItsAssigneeAndFindsNoOtherPublishesTaskUnassigned() {
        UUID warehouse = warehouse();
        UUID only = worker(warehouse);
        UUID task = task(warehouse, "ASSIGNED", only);

        assignment.reassign(task, AssignmentReason.ABSENCE);

        assertThat(statusOf(task)).isEqualTo("UNASSIGNED");
        var data = eventsOf(task).getFirst().path("data");
        assertThat(typesOf(task)).containsExactly("TaskUnassigned");
        assertThat(data.path("reason").asString()).isEqualTo("NO_AVAILABLE_WORKER");
        assertThat(data.path("previousAssigneeUserId").asString()).isEqualTo(userOf(only).toString());
        assertThat(data.has("occurredAt")).isTrue();
    }

    @Test
    void step2_reassigningExcludesThePreviousAssigneeAndPublishesTaskAssigned() {
        UUID warehouse = warehouse();
        UUID previous = worker(warehouse);
        UUID other = worker(warehouse);
        UUID task = task(warehouse, "ASSIGNED", previous);
        task(warehouse, "ASSIGNED", other);
        task(warehouse, "ASSIGNED", other);

        assignment.reassign(task, AssignmentReason.ASSIGNEE_DEACTIVATED);

        assertThat(assigneeOf(task)).isEqualTo(other);
        var data = eventsOf(task).getFirst().path("data");
        assertThat(data.path("previousAssigneeUserId").asString()).isEqualTo(userOf(previous).toString());
        assertThat(data.path("assignedByUserId").asString()).isEqualTo("system:warehouse-service");
        assertThat(data.path("reason").asString()).isEqualTo("ASSIGNEE_DEACTIVATED");
        assertThat(data.has("assignedAt")).isTrue();
    }

    @Test
    void ac021_7_startedAndClosedTasksAreNeverMoved() {
        UUID warehouse = warehouse();
        UUID first = worker(warehouse);
        worker(warehouse);
        UUID started = task(warehouse, "IN_PROGRESS", first);
        UUID done = task(warehouse, "COMPLETED", first);

        assignment.reassign(started, AssignmentReason.ABSENCE);
        assignment.reassign(done, AssignmentReason.ABSENCE);
        assignment.retryUnassigned(warehouse, AssignmentReason.WORKER_AVAILABLE);

        assertThat(assigneeOf(started)).isEqualTo(first);
        assertThat(statusOf(started)).isEqualTo("IN_PROGRESS");
        assertThat(assigneeOf(done)).isEqualTo(first);
        assertThat(eventsOf(started)).isEmpty();
        assertThat(eventsOf(done)).isEmpty();
    }

    @Test
    void ac021_6_concurrentDecisionsDoNotCountTheSameSnapshot() throws Exception {
        UUID warehouse = warehouse();
        List<UUID> workers = List.of(worker(warehouse), worker(warehouse), worker(warehouse));
        List<Callable<UUID>> creations = java.util.stream.IntStream.range(0, 6)
                .<Callable<UUID>>mapToObj(i -> () -> newTask(warehouse)).toList();

        // all six are inside their transaction, waiting for the decision lock, before any of them decides
        overlap(holdDecisionLock(), creations);

        for (UUID worker : workers) {
            assertThat(jdbc.sql("SELECT count(*) FROM task WHERE assignee_staff_member_id = ?").param(worker)
                    .query(Integer.class).single()).isEqualTo(2);
        }
    }

    @Test
    void aDeactivationCommittedDuringTheDecisionIsSeen() throws Exception {
        UUID warehouse = warehouse();
        UUID leaving = worker(warehouse);
        UUID staying = worker(warehouse);
        task(warehouse, "ASSIGNED", staying); // the leaving worker is the better choice

        var deactivation = openTransaction("SELECT id FROM staff_member WHERE id = '" + leaving + "' FOR UPDATE; "
                + "UPDATE staff_member SET status = 'INACTIVE' WHERE id = '" + leaving + "'");
        List<UUID> created = overlap(deactivation, List.of(() -> newTask(warehouse)));

        assertThat(assigneeOf(created.getFirst())).isEqualTo(staying);
    }

    @Test
    void aMembershipRemovedDuringTheDecisionIsSeen() throws Exception {
        UUID warehouse = warehouse();
        UUID leaving = worker(warehouse);

        var removal = openTransaction("SELECT id FROM staff_member WHERE id = '" + leaving + "' FOR UPDATE; "
                + "DELETE FROM staff_membership WHERE staff_member_id = '" + leaving + "'");
        List<UUID> created = overlap(removal, List.of(() -> newTask(warehouse)));

        assertThat(statusOf(created.getFirst())).isEqualTo("UNASSIGNED");
    }

    @Test
    void uc004_a1_tasksOfAnInactiveWarehouseStayUnassigned_andReactivationAssignsThemOldestFirst() throws Exception {
        UUID warehouse = warehouse("UTC", false);
        UUID first = worker(warehouse);
        UUID second = worker(warehouse);
        assignedAt(second, warehouse, "2026-03-01T08:00:00Z");
        UUID oldest = newTask(warehouse);
        UUID newest = newTask(warehouse);
        assertThat(statusOf(oldest)).isEqualTo("UNASSIGNED");
        assignment.retryUnassigned(warehouse, AssignmentReason.WORKER_AVAILABLE);
        assertThat(statusOf(oldest)).isEqualTo("UNASSIGNED");

        String admin = TestTokens.token(UUID.randomUUID().toString(), List.of(Roles.ADMIN), null, null);
        mvc.perform(post("/api/v1/warehouses/{id}/reactivate", warehouse)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin)
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isOk());

        assertThat(assigneeOf(oldest)).isEqualTo(first);
        assertThat(assigneeOf(newest)).isEqualTo(second);
        assertThat(typesOf(oldest)).containsExactly("TaskCreated", "TaskAssigned");
        var data = eventsOf(oldest).getLast().path("data");
        assertThat(data.path("reason").asString()).isEqualTo("WORKER_AVAILABLE");
        assertThat(data.has("previousAssigneeUserId")).isFalse();
    }
}
