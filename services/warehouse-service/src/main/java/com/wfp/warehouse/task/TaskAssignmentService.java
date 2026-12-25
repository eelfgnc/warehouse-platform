package com.wfp.warehouse.task;

import com.wfp.warehouse.warehouse.TaskWarehouse;
import com.wfp.warehouse.warehouse.WarehouseService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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
     * (UC-WAREHOUSE-018). Each task in its own short transaction; one that fails is logged and stays.
     */
    public void reassignAbsent(UUID staffMemberId, AssignmentReason reason) {
        var transaction = newTransaction();
        List<UUID> ids = transaction.execute(status -> tasks.assignedIds(staffMemberId));
        for (UUID id : ids) {
            try {
                transaction.executeWithoutResult(status -> reassignIfAbsent(id, staffMemberId, reason));
            } catch (RuntimeException e) {
                log.error("Could not reassign task {}", id, e);
            }
        }
    }

    /** Asks again under the locks: the task may be started or moved, the absence removed. */
    private void reassignIfAbsent(UUID taskId, UUID staffMemberId, AssignmentReason reason) {
        UUID warehouseId = tasks.warehouseIdOf(taskId).orElseThrow();
        TaskWarehouse warehouse = warehouses.lockForTasks(warehouseId);
        Task task = lockTask(taskId);
        if (task.getStatus() != TaskStatus.ASSIGNED || !staffMemberId.equals(task.getAssigneeStaffMemberId())) {
            return;
        }
        assignments.lockDecisions();
        // the lock keeps a removal of the absence waiting until the task is moved, so its retry sees the task
        if (assignments.lockAndCheckAbsent(staffMemberId, today(warehouse))) {
            move(task, warehouse, reason);
        }
    }

    private void move(Task task, TaskWarehouse warehouse, AssignmentReason reason) {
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
    }

    /**
     * Retries the {@code UNASSIGNED} tasks of a warehouse, oldest first, each in its own short transaction
     * (UC-WAREHOUSE-021 A2). A task that fails is logged and stays as it is for a later trigger.
     */
    public void retryUnassigned(UUID warehouseId, AssignmentReason reason) {
        var transaction = newTransaction();
        List<UUID> ids = transaction.execute(status -> {
            // waits for running decisions, so a task one of them just left without a worker is listed too
            assignments.lockDecisions();
            return tasks.unassignedIds(warehouseId);
        });
        for (UUID id : ids) {
            try {
                transaction.executeWithoutResult(status -> assignUnassigned(id, warehouseId, reason));
            } catch (RuntimeException e) {
                log.error("Could not retry the assignment of task {}", id, e);
            }
        }
    }

    private void assignUnassigned(UUID taskId, UUID warehouseId, AssignmentReason reason) {
        TaskWarehouse warehouse = warehouses.lockForTasks(warehouseId);
        if (!warehouse.active()) {
            return;
        }
        Task task = lockTask(taskId);
        if (task.getStatus() != TaskStatus.UNASSIGNED) {
            return;
        }
        choose(warehouse, warehouseId, null).ifPresent(candidate -> {
            Instant now = now();
            task.assignTo(candidate.staffMemberId(), now);
            tasks.saveAndFlush(task);
            assignments.insertHistory(taskId, null, candidate.staffMemberId(), reason, now);
            events.assigned(task, null, reason);
        });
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
