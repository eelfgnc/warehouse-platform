package com.wfp.warehouse.task;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.support.TestTokens;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** UC-WAREHOUSE-026 (start) and UC-WAREHOUSE-027 (manual assignment) against PostgreSQL. */
class TaskActionIntegrationTest extends TaskApiTestBase {

    @Autowired TaskAssignmentService engine;
    @Autowired TransactionTemplate tx;

    @Test
    void uc026_ac1_theAssigneeStartsTheTask() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        UUID task = task(warehouse, "ASSIGNED", worker);

        Answer answer = start(as(worker), task);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body().path("status").asString()).isEqualTo("IN_PROGRESS");
        assertThat(answer.body().path("version").asLong()).isEqualTo(1);
        assertThat(answer.body().has("startedAt")).isTrue();
        assertThat(jdbc.sql("SELECT started_by_staff_member_id = ? AND updated_by = ? FROM task WHERE id = ?")
                .params(worker, userOf(worker), task).query(Boolean.class).single()).isTrue();
        assertThat(typesOf(task)).containsExactly("TaskStarted");
        JsonNode event = eventsOf(task).getFirst();
        assertThat(event.path("type").asString()).isEqualTo("warehouse.TaskStarted.v1");
        assertThat(event.path("subject").asString()).isEqualTo(task.toString());
        assertThat(event.has("sellerid")).isTrue();
        JsonNode data = event.path("data");
        // the fields of fulfillment-service's TaskStarted record and of events.md
        assertThat(data.propertyNames()).contains("taskId", "taskType", "warehouseId", "sellerId", "sourceType",
                "sourceId", "sourceNumber", "status", "assigneeStaffMemberId", "assigneeUserId", "startedByUserId",
                "startedAt");
        assertThat(data.path("startedByUserId").asString()).isEqualTo(userOf(worker).toString());
        assertThat(data.path("status").asString()).isEqualTo("IN_PROGRESS");
        assertThat(data.path("startedAt").asString()).isEqualTo(answer.body().path("startedAt").asString());
        assertThat(auditsOf(task)).isEmpty();
    }

    @Test
    void uc026_ac2ac3_aSecondStartAndAStaleVersionAreRejected() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        UUID task = task(warehouse, "ASSIGNED", worker);

        Answer stale = send(as(worker), "/api/v1/tasks/" + task + "/start", "{\"version\":5}", null);
        assertThat(stale.status()).isEqualTo(409);
        assertThat(stale.code()).isEqualTo("CONCURRENT_MODIFICATION");
        assertThat(send(as(worker), "/api/v1/tasks/" + task + "/start", "{\"version\":0}", null).status())
                .isEqualTo(200);
        Answer again = start(as(worker), task);
        assertThat(again.status()).isEqualTo(409);
        assertThat(again.code()).isEqualTo("TASK_ALREADY_STARTED");
        assertThat(typesOf(task)).containsExactly("TaskStarted");
    }

    @Test
    void uc026_ac4_onlyTheAssigneeStarts() throws Exception {
        UUID warehouse = warehouse();
        UUID assignee = worker(warehouse);
        UUID other = worker(warehouse);
        UUID manager = manager(warehouse);
        UUID task = task(warehouse, "ASSIGNED", assignee);
        UUID unassigned = task(warehouse, "UNASSIGNED", null);

        for (UUID id : List.of(task, unassigned)) {
            Answer byManager = start(as(manager), id);
            assertThat(byManager.status()).isEqualTo(422);
            assertThat(byManager.code()).isEqualTo("TASK_NOT_ASSIGNED_TO_CALLER");
            Answer byWorker = start(as(other), id);
            assertThat(byWorker.status()).isEqualTo(404);
            assertThat(byWorker.code()).isEqualTo("RESOURCE_NOT_FOUND");
        }
        assertThat(start(as(manager(warehouse())), task).status()).isEqualTo(404);
        assertThat(start(as(assignee), UUID.randomUUID()).status()).isEqualTo(404);
        assertThat(typesOf(task)).isEmpty();
    }

    @Test
    void uc026_a1_aManagerStartsATaskOfTheirOwn_evenInADeactivatedWarehouse() throws Exception {
        UUID warehouse = warehouse("UTC", false);
        UUID manager = manager(warehouse);
        UUID task = task(warehouse, "ASSIGNED", manager);

        assertThat(start(as(manager), task).status()).isEqualTo(200);
    }

    @Test
    void uc026_e4e6_closedTasksAndForbiddenCallers() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        UUID done = task(warehouse, "COMPLETED", worker);
        Answer closed = start(as(worker), done);
        assertThat(closed.status()).isEqualTo(409);
        assertThat(closed.code()).isEqualTo("INVALID_STATE_TRANSITION");

        UUID task = task(warehouse, "ASSIGNED", worker);
        assertThat(start(null, task).status()).isEqualTo(401);
        assertThat(start(admin(), task).status()).isEqualTo(403);
        assertThat(start(TestTokens.bearer(Roles.SELLER), task).status()).isEqualTo(403);
        UUID inactive = staff("WAREHOUSE_WORKER", "INACTIVE", warehouse);
        Answer gone = start(as(inactive), task(warehouse, "ASSIGNED", inactive));
        assertThat(gone.status()).isEqualTo(403);
    }

    @Test
    void uc026_ac5_aStartedTaskIsNotMovedByTheEngine() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        worker(warehouse);
        UUID task = task(warehouse, "ASSIGNED", worker);
        start(as(worker), task);

        for (var reason : List.of(AssignmentReason.ABSENCE, AssignmentReason.ASSIGNEE_DEACTIVATED,
                AssignmentReason.START_OF_DAY)) {
            engine.reassign(task, reason);
        }

        assertThat(assigneeOf(task)).isEqualTo(worker);
        assertThat(statusOf(task)).isEqualTo("IN_PROGRESS");
    }

    @Test
    void uc027_ac1_aManagerAssignsAnUnassignedTask() throws Exception {
        UUID warehouse = warehouse();
        UUID manager = manager(warehouse);
        UUID worker = worker(warehouse);
        UUID task = task(warehouse, "UNASSIGNED", null);

        Answer answer = assign(as(manager), task, worker, 0);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body().path("status").asString()).isEqualTo("ASSIGNED");
        assertThat(answer.body().path("assignee").path("staffMemberId").asString()).isEqualTo(worker.toString());
        assertThat(answer.body().path("version").asLong()).isEqualTo(1);
        assertThat(answer.body().path("assignmentHistory").get(0).path("reason").asString()).isEqualTo("MANUAL");
        JsonNode data = eventsOf(task).getFirst().path("data");
        assertThat(typesOf(task)).containsExactly("TaskAssigned");
        assertThat(data.path("reason").asString()).isEqualTo("MANUAL");
        assertThat(data.path("assignedByUserId").asString()).isEqualTo(userOf(manager).toString());
        assertThat(data.path("assigneeUserId").asString()).isEqualTo(userOf(worker).toString());
        assertThat(data.has("previousAssigneeUserId")).isFalse();
        assertThat(data.has("assignedAt")).isTrue();
        assertThat(auditsOf(task)).hasSize(1);
        JsonNode audit = auditsOf(task).getFirst().path("data");
        assertThat(audit.path("action").asString()).isEqualTo("TASK_REASSIGNED");
        assertThat(audit.path("resourceType").asString()).isEqualTo("TASK");
        assertThat(audit.path("warehouseId").asString()).isEqualTo(warehouse.toString());
        assertThat(audit.has("sellerId")).isTrue();
        assertThat(audit.path("actorId").asString()).isEqualTo(userOf(manager).toString());
        assertThat(audit.path("details").path("newAssigneeStaffMemberId").asString()).isEqualTo(worker.toString());
    }

    @Test
    void uc027_ac2_reassigningAStartedTaskKeepsItStarted_andAdminMayDoIt() throws Exception {
        UUID warehouse = warehouse();
        UUID first = worker(warehouse);
        UUID manager = manager(warehouse);
        UUID task = task(warehouse, "IN_PROGRESS", first);

        // A1: a manager, also as the target
        Answer answer = assign(admin(), task, manager, 0);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body().path("status").asString()).isEqualTo("IN_PROGRESS");
        assertThat(answer.body().has("startedAt")).isTrue();
        assertThat(jdbc.sql("SELECT started_by_staff_member_id FROM task WHERE id = ?").param(task)
                .query(UUID.class).single()).isEqualTo(first);
        JsonNode data = eventsOf(task).getFirst().path("data");
        assertThat(data.path("status").asString()).isEqualTo("IN_PROGRESS");
        assertThat(data.path("previousAssigneeUserId").asString()).isEqualTo(userOf(first).toString());
        assertThat(auditsOf(task).getFirst().path("data").path("details").path("previousAssigneeStaffMemberId")
                .asString()).isEqualTo(first.toString());
        // BR-5: the previous assignee has lost the task
        assertThat(read(as(first), "/api/v1/tasks/" + task).status()).isEqualTo(404);
    }

    @Test
    void uc027_a2_anAbsentTargetIsAllowed() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        absent(worker, java.time.LocalDate.now().minusDays(1), java.time.LocalDate.now().plusDays(1));

        assertThat(assign(admin(), task(warehouse, "UNASSIGNED", null), worker, 0).status()).isEqualTo(200);
    }

    @Test
    void uc027_ac3_theTargetMustBeAnActiveMemberOfTheWarehouse() throws Exception {
        UUID warehouse = warehouse();
        UUID task = task(warehouse, "UNASSIGNED", null);
        UUID inactive = staff("WAREHOUSE_WORKER", "INACTIVE", warehouse);
        UUID provisioning = staff("WAREHOUSE_WORKER", "PROVISIONING");
        jdbc.sql("INSERT INTO staff_membership (staff_member_id, warehouse_id, created_by) VALUES (?, ?, ?)")
                .params(provisioning, warehouse, UUID.randomUUID()).update();
        UUID outsider = worker(warehouse());

        for (UUID target : List.of(inactive, provisioning)) {
            Answer answer = assign(admin(), task, target, 0);
            assertThat(answer.status()).isEqualTo(422);
            assertThat(answer.code()).isEqualTo("ASSIGNEE_INACTIVE");
        }
        for (UUID target : List.of(outsider, UUID.randomUUID())) {
            Answer answer = assign(admin(), task, target, 0);
            assertThat(answer.status()).isEqualTo(422);
            assertThat(answer.code()).isEqualTo("ASSIGNEE_NOT_IN_WAREHOUSE");
        }
        assertThat(statusOf(task)).isEqualTo("UNASSIGNED");
        assertThat(typesOf(task)).isEmpty();
        assertThat(auditsOf(task)).isEmpty();
    }

    @Test
    void uc027_ac4ac5_inactiveWarehouse_closedTask_staleVersion() throws Exception {
        UUID inactive = warehouse("UTC", false);
        Answer warehouseOff = assign(admin(), task(inactive, "UNASSIGNED", null), worker(inactive), 0);
        assertThat(warehouseOff.status()).isEqualTo(422);
        assertThat(warehouseOff.code()).isEqualTo("WAREHOUSE_INACTIVE");

        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        Answer closed = assign(admin(), task(warehouse, "COMPLETED", worker), worker(warehouse), 0);
        assertThat(closed.status()).isEqualTo(409);
        assertThat(closed.code()).isEqualTo("INVALID_STATE_TRANSITION");

        UUID task = task(warehouse, "UNASSIGNED", null);
        Answer stale = assign(admin(), task, worker, 7);
        assertThat(stale.status()).isEqualTo(409);
        assertThat(stale.code()).isEqualTo("CONCURRENT_MODIFICATION");
        assertThat(historyRowsOf(task)).isZero();
    }

    @Test
    void uc027_ac6_tl15_assigningToTheCurrentAssigneeChangesNothing() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        UUID task = task(warehouse, "ASSIGNED", worker);

        Answer answer = assign(admin(), task, worker, 0);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body().path("version").asLong()).isZero();
        assertThat(historyRowsOf(task)).isZero();
        assertThat(typesOf(task)).isEmpty();
        assertThat(auditsOf(task)).isEmpty();
    }

    @Test
    void uc027_ac7ac8ac9_errors() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        UUID task = task(warehouse, "UNASSIGNED", null);
        String url = "/api/v1/tasks/" + task + "/assign";

        assertThat(assign(as(worker), task, worker, 0).status()).isEqualTo(403);
        assertThat(assign(TestTokens.bearer(Roles.SELLER), task, worker, 0).status()).isEqualTo(403);
        assertThat(assign(null, task, worker, 0).status()).isEqualTo(401);
        assertThat(assign(as(manager(warehouse())), task, worker, 0).status()).isEqualTo(404);
        assertThat(assign(admin(), UUID.randomUUID(), worker, 0).status()).isEqualTo(404);
        assertThat(assign(as(staff("WAREHOUSE_MANAGER", "INACTIVE", warehouse)), task, worker, 0).status())
                .isEqualTo(403);
        for (String body : List.of("{}", "{\"version\":0}", "{\"assigneeStaffMemberId\":\"" + worker + "\"}")) {
            Answer answer = send(admin(), url, body, null);
            assertThat(answer.status()).as(body).isEqualTo(422);
            assertThat(answer.code()).as(body).isEqualTo("VALIDATION_FAILED");
        }
        Answer malformed = send(admin(), url, "{\"version\":\"0\"}", null);
        assertThat(malformed.status()).isEqualTo(400);
        assertThat(malformed.code()).isEqualTo("MALFORMED_REQUEST");
        assertThat(statusOf(task)).isEqualTo("UNASSIGNED");
    }

    @Test
    void theSameRequestWithTheSameKeyRunsOnce() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        UUID task = task(warehouse, "UNASSIGNED", null);
        String key = UUID.randomUUID().toString();
        String body = "{\"assigneeStaffMemberId\":\"" + worker + "\",\"version\":0}";
        String url = "/api/v1/tasks/" + task + "/assign";

        Answer first = send(admin(), url, body, key);
        Answer replay = send(admin(), url, body, key);
        assertThat(replay.status()).isEqualTo(200);
        assertThat(replay.body()).isEqualTo(first.body());
        assertThat(historyRowsOf(task)).isEqualTo(1);
        assertThat(send(admin(), url, body.replace("\"version\":0", "\"version\":1"), key).code())
                .isEqualTo("IDEMPOTENCY_KEY_REUSED");

        String startKey = UUID.randomUUID().toString();
        String startUrl = "/api/v1/tasks/" + task + "/start";
        assertThat(send(as(worker), startUrl, null, startKey).status()).isEqualTo(200);
        assertThat(send(as(worker), startUrl, null, startKey).status()).isEqualTo(200);
        assertThat(typesOf(task)).containsExactly("TaskAssigned", "TaskStarted");
    }
}
