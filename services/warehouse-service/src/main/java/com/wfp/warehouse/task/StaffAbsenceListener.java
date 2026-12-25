package com.wfp.warehouse.task;

import com.wfp.warehouse.staff.StaffAbsenceRecorded;
import com.wfp.warehouse.staff.StaffAbsenceRemoved;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * UC-WAREHOUSE-018 step 4 and UC-WAREHOUSE-020 step 4: after the absence is committed, the tasks are moved, each in
 * its own transaction, before the response is sent. If the service stops in between, they wait for the next trigger.
 */
@Component
@RequiredArgsConstructor
class StaffAbsenceListener {

    private final TaskAssignmentService assignment;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onRecorded(StaffAbsenceRecorded event) {
        assignment.reassignAbsent(event.staffMemberId(), AssignmentReason.ABSENCE);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onRemoved(StaffAbsenceRemoved event) {
        event.warehouseIds().forEach(warehouseId ->
                assignment.retryUnassigned(warehouseId, AssignmentReason.WORKER_AVAILABLE));
    }
}
