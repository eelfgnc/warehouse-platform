package com.wfp.warehouse.task;

import com.wfp.warehouse.common.security.CurrentUser;
import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.common.security.WarehouseScope;
import com.wfp.warehouse.staff.CallerWarehouseScope;
import com.wfp.warehouse.task.dto.TaskResponse;
import com.wfp.warehouse.task.dto.TaskSummaryResponse;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-WAREHOUSE-025. Admins see every task, managers those of their warehouses, workers only those of their
 * warehouses of which they are the current assignee.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class TaskQueryService {

    /** The caller's filters; null or empty means "not filtered". */
    record Filters(Collection<TaskStatus> statuses, Collection<TaskType> types, UUID warehouseId, UUID assigneeId,
                   SourceType sourceType, UUID sourceId) {
    }

    private final TaskSearchRepository search;
    private final TaskAccessRepository access;
    private final CallerWarehouseScope callerScope;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<TaskSummaryResponse> list(CurrentUser user, Filters filters, int page, int size, Sort sort) {
        var request = PageRequest.of(page, size, sort);
        Page<TaskSummaryResponse> nothing = new PageImpl<>(List.of(), request, 0);
        WarehouseScope scope = callerScope.of(user);
        if (scope.isNone() || (filters.warehouseId() != null && !scope.canAccess(filters.warehouseId()))) {
            return nothing;
        }
        UUID assignee = filters.assigneeId();
        if (seesOwnTasksOnly(user)) {
            UUID own = access.activeStaffId(user.userId()).orElse(null);
            if (own == null || (assignee != null && !assignee.equals(own))) {
                return nothing;
            }
            assignee = own;
        }
        return search.find(new TaskSearchRepository.Filter(filters.statuses(), filters.types(), filters.warehouseId(),
                scope.isUnrestricted() ? null : scope.warehouseIds(), assignee, filters.sourceType(),
                filters.sourceId()), request);
    }

    /** A task that the caller may not see is {@code 404}, never {@code 403} (E1). */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TaskResponse get(CurrentUser user, UUID taskId) {
        WarehouseScope scope = callerScope.of(user);
        Optional<UUID> own = seesOwnTasksOnly(user) ? access.activeStaffId(user.userId()) : Optional.empty();
        return search.findById(taskId)
                .filter(task -> scope.canAccess(task.warehouseId()))
                .filter(task -> !seesOwnTasksOnly(user) || (own.isPresent() && task.assignee() != null
                        && own.get().equals(task.assignee().staffMemberId())))
                .orElseThrow(() -> TaskActionService.notFound(taskId));
    }

    /** The answer of an action, whose caller has been checked already; joins that transaction. */
    @Transactional
    public TaskResponse detail(UUID taskId) {
        return search.findById(taskId).orElseThrow();
    }

    private static boolean seesOwnTasksOnly(CurrentUser user) {
        return !user.isAdmin() && !user.hasRole(Roles.WAREHOUSE_MANAGER);
    }
}
