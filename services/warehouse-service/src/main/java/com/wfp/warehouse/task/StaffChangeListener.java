package com.wfp.warehouse.task;

import com.wfp.warehouse.staff.StaffBecameAvailable;
import com.wfp.warehouse.staff.StaffDeactivated;
import com.wfp.warehouse.staff.StaffMembershipChanged;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * UC-WAREHOUSE-012 step 6, 013 step 5 and 014: after the staff change is committed, the tasks are moved, each in its
 * own transaction, before the response is sent (the lock order of the engine forbids moving them in the transaction
 * of the change).
 */
@Component
@RequiredArgsConstructor
class StaffChangeListener {

    private final TaskAssignmentService assignment;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onDeactivated(StaffDeactivated event) {
        assignment.reassignDeactivated(event.staffMemberId());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onMembershipChanged(StaffMembershipChanged event) {
        if (!event.removedWarehouseIds().isEmpty()) {
            assignment.reassignRemoved(event.staffMemberId(), event.removedWarehouseIds());
        }
        assignment.retryUnassigned(event.addedWarehouseIds(), AssignmentReason.WORKER_AVAILABLE);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onAvailable(StaffBecameAvailable event) {
        assignment.retryUnassigned(event.warehouseIds(), AssignmentReason.WORKER_AVAILABLE);
    }
}
