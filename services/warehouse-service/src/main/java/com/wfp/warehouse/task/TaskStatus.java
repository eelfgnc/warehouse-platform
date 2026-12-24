package com.wfp.warehouse.task;

/** State machine: architecture/database/warehouse-service.md, 6.1. */
public enum TaskStatus {
    UNASSIGNED, ASSIGNED, IN_PROGRESS, COMPLETED, CANCELLED;

    boolean isOpen() {
        return this != COMPLETED && this != CANCELLED;
    }
}
