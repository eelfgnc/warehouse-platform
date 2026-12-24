package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.inbox.NonRetryableEventException;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A started picking task moves its order to PICKING (UC-FULFILLMENT-008), in the transaction of the consumer. No
 * event and no audit entry (BR-3).
 *
 * <p>Only an order that is READY_FOR_PICKING changes (BR-1). The update checks the version, so a concurrent
 * cancellation (or, later, pick) rolls this transaction back, inbox row included, and the redelivery sees the new
 * status.
 */
@Service
@RequiredArgsConstructor
@Slf4j
class PickingStartService {

    private final FulfillmentOrderRepository orders;
    private final Clock clock;

    @Transactional(propagation = Propagation.MANDATORY)
    public void started(TaskStarted task) {
        if (!task.isPickingOfAnOrder()) {
            return; // A1
        }
        // E2, TL-9: a picking task only exists because this service announced the order
        FulfillmentOrder order = orders.findById(task.sourceId()).orElseThrow(
                () -> new NonRetryableEventException("Order " + task.sourceId() + " does not exist"));
        if (!order.getSellerId().equals(task.sellerId())) {
            throw new NonRetryableEventException("Task of order " + order.getId() + ": not the order's seller");
        }
        if (order.getStatus() != OrderStatus.READY_FOR_PICKING) {
            log.info("Ignoring a started picking task for order {} in status {}", order.getId(), order.getStatus());
            return; // A2
        }
        if (!order.getWarehouseId().equals(task.warehouseId())) {
            throw new NonRetryableEventException("Task of order " + order.getId() + ": not the order's warehouse");
        }
        order.startPicking(task.taskId(), task.startedByUserId(), task.startedAt(),
                clock.instant().truncatedTo(ChronoUnit.MILLIS));
        orders.saveAndFlush(order);
    }
}
