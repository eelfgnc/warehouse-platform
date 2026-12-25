package com.wfp.warehouse.task;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Races of UC-WAREHOUSE-026 and 027 as real parallel transactions: a blocker holds a lock, the calls queue behind
 * it in a known order, and then it commits. A deadlock would surface as an unexpected status.
 */
class TaskActionConcurrencyTest extends TaskApiTestBase {

    @Autowired TaskLifecycleService lifecycle;
    @Autowired TaskAssignmentService engine;
    @Autowired com.wfp.warehouse.warehouse.WarehouseService warehouses;
    @Autowired TransactionTemplate tx;

    private Connection lockTask(UUID task) throws Exception {
        return openTransaction("SELECT id FROM task WHERE id = '" + task + "' FOR UPDATE");
    }

    private Connection lockStaff(UUID staffMemberId) throws Exception {
        return openTransaction("SELECT id FROM staff_member WHERE id = '" + staffMemberId + "' FOR UPDATE");
    }

    private Callable<String> call(Callable<Answer> request) {
        return () -> {
            Answer answer = request.call();
            return answer.status() == 200 ? "200" : answer.status() + " " + answer.code();
        };
    }

    /** What the listener of a result or cancel event does, in its own transaction. */
    private Callable<String> event(UUID task, boolean cancel) {
        return () -> {
            tx.executeWithoutResult(s -> {
                var row = jdbc.sql("SELECT warehouse_id, source_id FROM task WHERE id = ?").param(task)
                        .query((rs, i) -> new UUID[] {rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)})
                        .single();
                warehouses.lockForTasks(row[0]);
                if (cancel) {
                    lifecycle.cancelOpen(SourceType.INBOUND_SHIPMENT, row[1], Instant.now(), "NOT_ARRIVED");
                } else {
                    lifecycle.complete(SourceType.INBOUND_SHIPMENT, row[1], TaskType.RECEIVING, Instant.now(), null);
                }
            });
            return "done";
        };
    }

    @Test
    void twoStartsOfOneTask_oneWins() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        UUID task = task(warehouse, "ASSIGNED", worker);
        String token = as(worker);

        List<String> results = overlap(lockTask(task),
                List.of(call(() -> start(token, task)), call(() -> start(token, task))));

        assertThat(results).containsExactly("200", "409 TASK_ALREADY_STARTED");
        assertThat(typesOf(task)).containsExactly("TaskStarted");
    }

    @Test
    void theSameStartSentTwiceAtOnce_withOneKey() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        UUID task = task(warehouse, "ASSIGNED", worker);
        String token = as(worker);
        String key = UUID.randomUUID().toString();
        Callable<String> request = call(() -> send(token, "/api/v1/tasks/" + task + "/start", null, key));

        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
             Connection blocker = lockTask(task)) {
            var first = executor.submit(request);
            awaitBlockedTransactions(1);
            try {
                assertThat(request.call()).isEqualTo("409 IDEMPOTENCY_KEY_IN_PROGRESS");
            } finally {
                blocker.commit();
            }
            assertThat(first.get()).isEqualTo("200");
        }
        assertThat(request.call()).isEqualTo("200");
        assertThat(typesOf(task)).containsExactly("TaskStarted");
    }

    @Test
    void startAgainstCancellation_bothOrders() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        String token = as(worker);

        UUID cancelledFirst = task(warehouse, "ASSIGNED", worker);
        assertThat(overlap(lockTask(cancelledFirst),
                List.of(event(cancelledFirst, true), call(() -> start(token, cancelledFirst)))))
                .containsExactly("done", "409 INVALID_STATE_TRANSITION");
        assertThat(typesOf(cancelledFirst)).containsExactly("TaskCancelled");

        UUID startedFirst = task(warehouse, "ASSIGNED", worker);
        assertThat(overlap(lockTask(startedFirst),
                List.of(call(() -> start(token, startedFirst)), event(startedFirst, true))))
                .containsExactly("200", "done");
        assertThat(statusOf(startedFirst)).isEqualTo("CANCELLED");
        assertThat(typesOf(startedFirst)).containsExactly("TaskStarted", "TaskCancelled");
    }

    @Test
    void startAgainstCompletion_bothOrders() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        String token = as(worker);

        UUID completedFirst = task(warehouse, "ASSIGNED", worker);
        assertThat(overlap(lockTask(completedFirst),
                List.of(event(completedFirst, false), call(() -> start(token, completedFirst)))))
                .containsExactly("done", "409 INVALID_STATE_TRANSITION");

        UUID startedFirst = task(warehouse, "ASSIGNED", worker);
        assertThat(overlap(lockTask(startedFirst),
                List.of(call(() -> start(token, startedFirst)), event(startedFirst, false))))
                .containsExactly("200", "done");
        assertThat(statusOf(startedFirst)).isEqualTo("COMPLETED");
    }

    @Test
    void assignAgainstStart_bothOrders() throws Exception {
        UUID warehouse = warehouse();
        UUID first = worker(warehouse);
        UUID second = worker(warehouse);
        String token = as(first);

        UUID assignedFirst = task(warehouse, "ASSIGNED", first);
        assertThat(overlap(lockTask(assignedFirst), List.of(call(() -> assign(admin(), assignedFirst, second, 0)),
                call(() -> start(token, assignedFirst))))).containsExactly("200", "404 RESOURCE_NOT_FOUND");
        assertThat(statusOf(assignedFirst)).isEqualTo("ASSIGNED");

        UUID startedFirst = task(warehouse, "ASSIGNED", first);
        assertThat(overlap(lockTask(startedFirst), List.of(call(() -> start(token, startedFirst)),
                call(() -> assign(admin(), startedFirst, second, 0)))))
                .containsExactly("200", "409 CONCURRENT_MODIFICATION");
        assertThat(assigneeOf(startedFirst)).isEqualTo(first);
    }

    @Test
    void twoAssignmentsOfTheSameVersion_oneWins() throws Exception {
        UUID warehouse = warehouse();
        UUID first = worker(warehouse);
        UUID second = worker(warehouse);
        UUID task = task(warehouse, "UNASSIGNED", null);

        assertThat(overlap(lockTask(task), List.of(call(() -> assign(admin(), task, first, 0)),
                call(() -> assign(admin(), task, second, 0)))))
                .containsExactly("200", "409 CONCURRENT_MODIFICATION");
        assertThat(assigneeOf(task)).isEqualTo(first);
        assertThat(historyRowsOf(task)).isEqualTo(1);
        assertThat(auditsOf(task)).hasSize(1);
    }

    @Test
    void manualAssignmentAgainstTheEngine_noDeadlock() throws Exception {
        UUID warehouse = warehouse();
        UUID first = worker(warehouse);
        UUID second = worker(warehouse);
        UUID task = task(warehouse, "ASSIGNED", first);
        Callable<String> reassign = () -> {
            engine.reassign(task, AssignmentReason.ABSENCE);
            return "done";
        };

        // the engine holds the task row and waits for the decision lock; the manual call waits for the task
        assertThat(overlap(holdDecisionLock(),
                List.of(reassign, call(() -> assign(admin(), task, first, 0)))))
                .containsExactly("done", "409 CONCURRENT_MODIFICATION");
        assertThat(assigneeOf(task)).isEqualTo(second);
    }

    @Test
    void assignAgainstADeactivationOfTheTarget_bothOrders() throws Exception {
        UUID warehouse = warehouse();
        UUID deactivatedFirst = linkedWorker(warehouse);
        UUID assignedFirst = linkedWorker(warehouse);
        UUID task = task(warehouse, "UNASSIGNED", null);

        assertThat(overlap(lockStaff(deactivatedFirst), List.of(call(() -> deactivate(deactivatedFirst)),
                call(() -> assign(admin(), task, deactivatedFirst, 0)))))
                .containsExactly("200", "422 ASSIGNEE_INACTIVE");
        assertThat(statusOf(task)).isEqualTo("UNASSIGNED");

        assertThat(overlap(lockStaff(assignedFirst), List.of(call(() -> assign(admin(), task, assignedFirst, 0)),
                call(() -> deactivate(assignedFirst))))).containsExactly("200", "200");
        // the assignment came first, so the deactivation takes the task away again; nobody else is left
        assertThat(statusOf(task)).isEqualTo("UNASSIGNED");
        assertThat(historyRowsOf(task)).isEqualTo(2);
    }

    @Test
    void startAgainstADeactivationOrAMembershipRemovalOfTheCaller() throws Exception {
        UUID warehouse = warehouse();
        UUID deactivated = worker(warehouse);
        UUID removed = worker(warehouse);
        UUID one = task(warehouse, "ASSIGNED", deactivated);
        UUID two = task(warehouse, "ASSIGNED", removed);
        String deactivatedToken = as(deactivated);
        String removedToken = as(removed);

        assertThat(overlap(openTransaction("UPDATE staff_member SET status = 'INACTIVE', deactivated_at = now() "
                        + "WHERE id = '" + deactivated + "'"),
                List.of(call(() -> start(deactivatedToken, one))))).containsExactly("403 ACCESS_DENIED");
        assertThat(overlap(openTransaction("SELECT id FROM staff_member WHERE id = '" + removed + "' FOR UPDATE; "
                        + "DELETE FROM staff_membership WHERE staff_member_id = '" + removed + "'"),
                List.of(call(() -> start(removedToken, two))))).containsExactly("404 RESOURCE_NOT_FOUND");
        assertThat(statusOf(one)).isEqualTo("ASSIGNED");
        assertThat(statusOf(two)).isEqualTo("ASSIGNED");
    }

    /** A worker with a sync job, as the staff API needs it. */
    private UUID linkedWorker(UUID warehouse) {
        UUID id = worker(warehouse);
        jdbc.sql("INSERT INTO keycloak_sync_job (staff_member_id) VALUES (?)").param(id).update();
        return id;
    }

    private Answer deactivate(UUID staffMemberId) throws Exception {
        return send(admin(), "/api/v1/staff-members/" + staffMemberId + "/deactivate", null, null);
    }
}
