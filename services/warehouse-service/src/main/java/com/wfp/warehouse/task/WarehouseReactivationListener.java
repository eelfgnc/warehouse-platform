package com.wfp.warehouse.task;

import com.wfp.warehouse.warehouse.WarehouseReactivated;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * UC-WAREHOUSE-004 reactivate step 3: after the reactivation is committed, its unassigned tasks are retried, each
 * in its own transaction, before the response is sent.
 */
@Component
@RequiredArgsConstructor
class WarehouseReactivationListener {

    private final TaskAssignmentService assignment;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onReactivated(WarehouseReactivated event) {
        assignment.retryUnassigned(event.warehouseId(), AssignmentReason.WORKER_AVAILABLE);
    }
}
