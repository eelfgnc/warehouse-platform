package com.wfp.warehouse.task;

import com.wfp.warehouse.common.error.ApiException;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** The business rules of starting and manually assigning a task (UC-WAREHOUSE-026 and 027). */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class TaskActionRules {

    /**
     * In this order: the caller is the assignee, the version matches if sent (TL-6: a mismatch is always this error),
     * the task is {@code ASSIGNED}. {@code callerStaffId} and {@code assignee} may be null.
     */
    static void requireStartable(TaskStatus status, UUID assignee, UUID callerStaffId, long version,
                                 Long expectedVersion) {
        if (callerStaffId == null || !callerStaffId.equals(assignee)) {
            throw ApiException.unprocessable("TASK_NOT_ASSIGNED_TO_CALLER", "The task is not assigned to you.");
        }
        requireVersion(version, expectedVersion);
        if (status == TaskStatus.IN_PROGRESS) {
            throw ApiException.conflict("TASK_ALREADY_STARTED", "The task has already been started.");
        }
        if (status != TaskStatus.ASSIGNED) {
            throw closedOrWrongState();
        }
    }

    static void requireAssignable(TaskStatus status, long version, Long expectedVersion) {
        requireVersion(version, expectedVersion);
        if (!status.isOpen()) {
            throw closedOrWrongState();
        }
    }

    /**
     * The target of a manual assignment: active first, then a member of the warehouse of the task. A null
     * {@code targetStatus} means there is no such staff member, which is "not in the warehouse".
     */
    static void requireEligible(String targetStatus, boolean member) {
        if (targetStatus != null && !"ACTIVE".equals(targetStatus)) {
            throw ApiException.unprocessable("ASSIGNEE_INACTIVE", "The staff member is not active.");
        }
        if (targetStatus == null || !member) {
            throw ApiException.unprocessable("ASSIGNEE_NOT_IN_WAREHOUSE",
                    "The staff member does not belong to the warehouse of the task.");
        }
    }

    private static void requireVersion(long version, Long expectedVersion) {
        if (expectedVersion != null && expectedVersion != version) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The task was changed in the meantime. Reload it and try again.");
        }
    }

    private static ApiException closedOrWrongState() {
        return ApiException.conflict("INVALID_STATE_TRANSITION", "The task is not in a state that allows this.");
    }
}
