package com.wfp.warehouse.task;

import com.wfp.warehouse.warehouse.TaskWarehouse;
import com.wfp.warehouse.warehouse.WarehouseService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The assignment engine (UC-WAREHOUSE-021), the one rule for every automatic trigger. Manual assignment is not
 * part of it ({@link TaskActionService}). Lock order in every path: warehouse row, task row, decision lock, staff row (events lock the
 * shipment context between the warehouse and the task).
 */
@Service
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class TaskAssignmentService {

    private static final BooleanSupplier ALWAYS = () -> true;

    private final TaskRepository tasks;
    private final AssignmentRepository assignments;
    private final TaskEvents events;
    private final WarehouseService warehouses;
    private final PlatformTransactionManager transactions;
    private final Clock clock;

    /**
     * Decides for a new task and inserts it; the caller publishes {@code TaskCreated} afterwards. Without a
     * candidate the task is {@code UNASSIGNED} and has no history.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void assignNew(Task task) {
        var candidate = choose(warehouses.lockForTasks(task.getWarehouseId()), task.getWarehouseId(), null);
        Instant now = now();
        candidate.ifPresent(chosen -> task.assignTo(chosen.staffMemberId(), now));
        tasks.saveAndFlush(task);
        candidate.ifPresent(chosen -> assignments.insertHistory(task.getId(), null, chosen.staffMemberId(),
                AssignmentReason.TASK_CREATED, now));
    }

    /**
     * Takes an {@code ASSIGNED} task away from its assignee (absence, deactivation, membership, start of day) and
     * gives it to another worker, or leaves it {@code UNASSIGNED}. Started and closed tasks are never touched.
     */
    @Transactional
    public void reassign(UUID taskId, AssignmentReason reason) {
        // only the column: a loaded entity would hide what others commit before the row is locked
        UUID warehouseId = tasks.warehouseIdOf(taskId).orElse(null);
        if (warehouseId == null) {
            return;
        }
        TaskWarehouse warehouse = warehouses.lockForTasks(warehouseId);
        Task task = lockTask(taskId);
        if (task.getStatus() != TaskStatus.ASSIGNED) {
            return;
        }
        move(task, warehouse, reason);
    }

    /**
     * Moves the not started tasks of a member away from them, in the warehouses where their absence covers today
     * (UC-WAREHOUSE-018). Like every batch here: each task in its own short transaction; one that fails is logged
     * and stays.
     */
    public void reassignAbsent(UUID staffMemberId, AssignmentReason reason) {
        each(assignedIds(staffMemberId), ALWAYS,
                id -> reassignIf(id, staffMemberId, reason, absent(staffMemberId)));
    }

    /** UC-WAREHOUSE-014: the not started tasks of a member who is still inactive, in every warehouse. */
    void reassignDeactivated(UUID staffMemberId) {
        each(assignedIds(staffMemberId), ALWAYS, id -> reassignIf(id, staffMemberId,
                AssignmentReason.ASSIGNEE_DEACTIVATED, (task, warehouse) -> assignments.lockAndCheckInactive(
                        staffMemberId)));
    }

    /** UC-WAREHOUSE-013: the not started tasks of a member in the warehouses they no longer belong to. */
    void reassignRemoved(UUID staffMemberId, Collection<UUID> warehouseIds) {
        each(assignedIds(staffMemberId), ALWAYS, id -> {
            // the warehouse of a task never changes
            if (!warehouseIds.contains(tasks.warehouseIdOf(id).orElseThrow())) {
                return false;
            }
            return reassignIf(id, staffMemberId, AssignmentReason.MEMBERSHIP_CHANGED,
                    (task, warehouse) -> assignments.lockAndCheckNotMember(staffMemberId, task.getWarehouseId()));
        });
    }

    /**
     * Step 1 of the start of day (UC-WAREHOUSE-028): the not started tasks whose assignee cannot do them today
     * (absent on the business date, inactive, or no member of the warehouse any more). Counts the tasks that went
     * to another worker.
     *
     * @param proceed asked before each task; false stops the batch
     */
    Batch reassignUnavailableIn(UUID warehouseId, LocalDate businessDate, BooleanSupplier proceed) {
        var listed = newTransaction().execute(status -> assignments.assignedToUnavailable(warehouseId, businessDate));
        Map<UUID, UUID> assignees = new LinkedHashMap<>();
        listed.forEach(task -> assignees.put(task.taskId(), task.staffMemberId()));
        // an inactive warehouse is skipped, also one deactivated while the job runs
        return each(assignees.keySet(), proceed, id -> reassignIf(id, assignees.get(id), AssignmentReason.START_OF_DAY,
                (task, warehouse) -> warehouse.active() && unavailable(assignees.get(id), warehouseId, warehouse)));
    }

    /** Retries each warehouse on its own, so one that fails does not stop the others. */
    void retryUnassigned(Collection<UUID> warehouseIds, AssignmentReason reason) {
        for (UUID warehouseId : warehouseIds) {
            try {
                retryUnassigned(warehouseId, reason);
            } catch (RuntimeException e) {
                log.error("Could not retry the unassigned tasks of warehouse {}", warehouseId, e);
            }
        }
    }

    /**
     * Retries the {@code UNASSIGNED} tasks of a warehouse, oldest first, each in its own short transaction
     * (UC-WAREHOUSE-021 A2). A task that fails is logged and stays as it is for a later trigger.
     */
    public void retryUnassigned(UUID warehouseId, AssignmentReason reason) {
        retryUnassigned(warehouseId, reason, ALWAYS);
    }

    /** Counts the tasks that got a worker. */
    Batch retryUnassigned(UUID warehouseId, AssignmentReason reason, BooleanSupplier proceed) {
        List<UUID> ids = newTransaction().execute(status -> {
            // waits for running decisions, so a task one of them just left without a worker is listed too
            assignments.lockDecisions();
            return tasks.unassignedIds(warehouseId);
        });
        return each(ids, proceed, id -> assignUnassigned(id, warehouseId, reason));
    }

    /** {@code firstFailure} names the first task that failed and the kind of error, never its message. */
    record Batch(int changed, int failed, String firstFailure) {
    }

    private List<UUID> assignedIds(UUID staffMemberId) {
        return newTransaction().execute(status -> tasks.assignedIds(staffMemberId));
    }

    private Batch each(Collection<UUID> ids, BooleanSupplier proceed, Predicate<UUID> step) {
        var transaction = newTransaction();
        int changed = 0;
        int failed = 0;
        String firstFailure = null;
        for (UUID id : ids) {
            if (!proceed.getAsBoolean()) {
                break;
            }
            try {
                if (Boolean.TRUE.equals(transaction.execute(status -> step.test(id)))) {
                    changed++;
                }
            } catch (RuntimeException e) {
                log.error("Could not decide the assignment of task {}", id, e);
                failed++;
                if (firstFailure == null) {
                    firstFailure = "task " + id + ": " + e.getClass().getSimpleName();
                }
            }
        }
        return new Batch(changed, failed, firstFailure);
    }

    /** The first check locks the member, so none of the reasons can change until the task is moved. */
    private boolean unavailable(UUID staffMemberId, UUID warehouseId, TaskWarehouse warehouse) {
        return assignments.lockAndCheckAbsent(staffMemberId, today(warehouse))
                || assignments.lockAndCheckInactive(staffMemberId)
                || assignments.lockAndCheckNotMember(staffMemberId, warehouseId);
    }

    private BiPredicate<Task, TaskWarehouse> absent(UUID staffMemberId) {
        return (task, warehouse) -> assignments.lockAndCheckAbsent(staffMemberId, today(warehouse));
    }

    /**
     * Asks again under the locks: the task may be started or moved, the reason to move it gone. {@code still} locks
     * the member, so whoever takes the reason away waits until the task is moved and then sees it.
     *
     * @return true if the task went to another worker
     */
    private boolean reassignIf(UUID taskId, UUID staffMemberId, AssignmentReason reason,
                               BiPredicate<Task, TaskWarehouse> still) {
        UUID warehouseId = tasks.warehouseIdOf(taskId).orElseThrow();
        TaskWarehouse warehouse = warehouses.lockForTasks(warehouseId);
        Task task = lockTask(taskId);
        if (task.getStatus() != TaskStatus.ASSIGNED || !staffMemberId.equals(task.getAssigneeStaffMemberId())) {
            return false;
        }
        assignments.lockDecisions();
        return still.test(task, warehouse) && move(task, warehouse, reason);
    }

    /** @return true if another worker got the task, false if it is {@code UNASSIGNED} now */
    private boolean move(Task task, TaskWarehouse warehouse, AssignmentReason reason) {
        UUID taskId = task.getId();
        UUID warehouseId = task.getWarehouseId();
        UUID previous = task.getAssigneeStaffMemberId();
        Optional<AssignmentRule.Candidate> candidate = choose(warehouse, warehouseId, previous);
        Instant now = now();
        UUID next = candidate.map(AssignmentRule.Candidate::staffMemberId).orElse(null);
        if (next == null) {
            task.unassign(now);
        } else {
            task.assignTo(next, now);
        }
        tasks.saveAndFlush(task);
        assignments.insertHistory(taskId, previous, next, reason, now);
        if (next == null) {
            events.unassigned(task, previous, now);
        } else {
            events.assigned(task, previous, reason);
        }
        return next != null;
    }

    private boolean assignUnassigned(UUID taskId, UUID warehouseId, AssignmentReason reason) {
        TaskWarehouse warehouse = warehouses.lockForTasks(warehouseId);
        if (!warehouse.active()) {
            return false;
        }
        Task task = lockTask(taskId);
        if (task.getStatus() != TaskStatus.UNASSIGNED) {
            return false;
        }
        var candidate = choose(warehouse, warehouseId, null);
        candidate.ifPresent(chosen -> {
            Instant now = now();
            task.assignTo(chosen.staffMemberId(), now);
            tasks.saveAndFlush(task);
            assignments.insertHistory(taskId, null, chosen.staffMemberId(), reason, now);
            events.assigned(task, null, reason);
        });
        return candidate.isPresent();
    }

    private TransactionTemplate newTransaction() {
        var transaction = new TransactionTemplate(transactions);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return transaction;
    }

    private LocalDate today(TaskWarehouse warehouse) {
        return LocalDate.now(clock.withZone(ZoneId.of(warehouse.timeZone())));
    }

    private Task lockTask(UUID taskId) {
        return tasks.findForUpdate(taskId).orElseThrow();
    }

    /** Empty for an inactive warehouse or without a candidate. */
    private Optional<AssignmentRule.Candidate> choose(TaskWarehouse warehouse, UUID warehouseId, UUID excluded) {
        if (!warehouse.active()) {
            return Optional.empty();
        }
        assignments.lockDecisions();
        LocalDate today = today(warehouse);
        while (true) {
            var choice = AssignmentRule.choose(assignments.candidates(warehouseId, today, excluded));
            if (choice.isEmpty()
                    || assignments.lockIfStillCandidate(choice.get().staffMemberId(), warehouseId, today)) {
                return choice;
            }
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
