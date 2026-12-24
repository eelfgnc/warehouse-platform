package com.wfp.warehouse.task;

/** Why the assignee changed (task history and {@code TaskAssigned.reason}). */
public enum AssignmentReason {
    TASK_CREATED, MANUAL, START_OF_DAY, ABSENCE, ASSIGNEE_DEACTIVATED, MEMBERSHIP_CHANGED, WORKER_AVAILABLE
}
