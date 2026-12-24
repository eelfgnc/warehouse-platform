package com.wfp.warehouse.task;

import com.wfp.warehouse.common.audit.AuditEventPublisher;
import com.wfp.warehouse.common.error.ApiException;
import com.wfp.warehouse.common.security.CurrentUser;
import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.common.security.WarehouseScope;
import com.wfp.warehouse.staff.CallerWarehouseScope;
import com.wfp.warehouse.task.dto.TaskResponse;
import com.wfp.warehouse.warehouse.TaskWarehouse;
import com.wfp.warehouse.warehouse.WarehouseService;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The two actions of staff on a task (UC-WAREHOUSE-026 and 027). Both keep the lock order of
 * {@link TaskAssignmentService}: warehouse row, task row, staff row. Neither takes the decision lock: they decide
 * nothing from the open-task counts, and the task row already serializes them with the engine and with events.
 */
@Service
@Transactional
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class TaskActionService {

    private final TaskRepository tasks;
    private final TaskAccessRepository access;
    private final AssignmentRepository assignments;
    private final TaskEvents events;
    private final TaskQueryService queries;
    private final CallerWarehouseScope callerScope;
    private final WarehouseService warehouses;
    private final AuditEventPublisher audit;
    private final Clock clock;

    /** UC-WAREHOUSE-026. A deactivated warehouse does not stop the assignee. */
    TaskResponse start(CurrentUser user, UUID taskId, Long expectedVersion) {
        WarehouseScope scope = callerScope.forWrite(user);
        UUID warehouseId = warehouseInScope(scope, taskId);
        warehouses.lockForTasks(warehouseId);
        Task task = lockTask(taskId);
        // the row lock keeps a deactivation or a membership change of the caller out until the commit
        UUID callerStaffId = access.lockStaffByUser(user.userId())
                .filter(staff -> "ACTIVE".equals(staff.status()))
                .orElseThrow(() -> new AccessDeniedException("The caller has no warehouse scope"))
                .id();
        if (!access.isMember(callerStaffId, warehouseId)
                || (!user.hasRole(Roles.WAREHOUSE_MANAGER) && !callerStaffId.equals(task.getAssigneeStaffMemberId()))) {
            throw notFound(taskId);
        }
        TaskActionRules.requireStartable(task.getStatus(), task.getAssigneeStaffMemberId(), callerStaffId,
                task.getVersion(), expectedVersion);

        task.start(callerStaffId, user.userId(), now());
        tasks.saveAndFlush(task);
        events.started(task, user.userId());
        return queries.detail(taskId);
    }

    /** UC-WAREHOUSE-027. Assigning to the current assignee changes and records nothing (TL-15). */
    TaskResponse assign(CurrentUser user, UUID taskId, UUID targetId, long expectedVersion) {
        WarehouseScope scope = callerScope.forWrite(user);
        UUID warehouseId = warehouseInScope(scope, taskId);
        TaskWarehouse warehouse = warehouses.lockForTasks(warehouseId);
        Task task = lockTask(taskId);
        TaskActionRules.requireAssignable(task.getStatus(), task.getVersion(), expectedVersion);
        if (!warehouse.active()) {
            throw ApiException.unprocessable("WAREHOUSE_INACTIVE", "The warehouse is inactive.");
        }
        // locked before it is checked: a deactivation or a membership change waits, or has committed and is seen
        Optional<TaskAccessRepository.Staff> target = access.lockStaff(targetId);
        TaskActionRules.requireEligible(target.map(TaskAccessRepository.Staff::status).orElse(null),
                access.isMember(targetId, warehouseId));

        UUID previous = task.getAssigneeStaffMemberId();
        if (!targetId.equals(previous)) {
            Instant now = now();
            task.assignManually(targetId, user.userId(), now);
            tasks.saveAndFlush(task);
            assignments.insertHistory(taskId, previous, targetId, AssignmentReason.MANUAL, user.userId(), now);
            events.assignedManually(task, previous, user.userId());
            Map<String, Object> details = new LinkedHashMap<>();
            if (previous != null) {
                details.put("previousAssigneeStaffMemberId", previous.toString());
            }
            details.put("newAssigneeStaffMemberId", targetId.toString());
            audit.record("TASK_REASSIGNED", "TASK", taskId, task.getSellerId(), warehouseId, details);
        }
        return queries.detail(taskId);
    }

    /** Reads only the column: a loaded entity would hide what others commit before the row is locked. */
    private UUID warehouseInScope(WarehouseScope scope, UUID taskId) {
        return tasks.warehouseIdOf(taskId).filter(scope::canAccess).orElseThrow(() -> notFound(taskId));
    }

    private Task lockTask(UUID taskId) {
        return tasks.findForUpdate(taskId).orElseThrow(() -> notFound(taskId));
    }

    static ApiException notFound(UUID taskId) {
        return ApiException.notFound("Task " + taskId + " was not found.");
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
