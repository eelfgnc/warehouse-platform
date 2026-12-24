package com.wfp.warehouse.task;

import java.util.UUID;
import org.springframework.stereotype.Component;

/** Lets tests of other packages run the retry of the package-private assignment engine. */
@Component
public class TaskAssignmentServiceAccess {

    private final TaskAssignmentService assignment;

    TaskAssignmentServiceAccess(TaskAssignmentService assignment) {
        this.assignment = assignment;
    }

    public void retryUnassigned(UUID warehouseId, AssignmentReason reason) {
        assignment.retryUnassigned(warehouseId, reason);
    }
}
