package com.wfp.warehouse.task.fulfillment;

import com.wfp.warehouse.common.inbox.IncomingEvent;
import com.wfp.warehouse.task.SourceProgress;
import com.wfp.warehouse.task.SourceRef;
import com.wfp.warehouse.task.SourceType;
import com.wfp.warehouse.task.TaskLifecycleService;
import com.wfp.warehouse.task.TaskType;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-WAREHOUSE-023, standard and return-to-seller orders alike. Replayed and out-of-order events are handled as
 * {@link SourceProgress} describes.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
@RequiredArgsConstructor
class FulfillmentOrderTasks {

    /** Ordered: a later constant supersedes the earlier ones. */
    private enum Stage { READY_FOR_PICKING, PICKED, PACKED, CANCELLED }

    private final TaskLifecycleService tasks;
    private final SourceProgress progress;

    void readyForPicking(IncomingEvent event, FulfillmentOrderEvents.ReadyForPicking data) {
        SourceRef source = source(data);
        var lines = data.pickList().stream()
                .map(l -> SourceProgress.line(l.productId(), l.sku(), l.quantity(), l.locationCode(),
                        l.units() == null ? 0 : l.units().size()))
                .toList();
        if (progress.apply(event, source, Stage.READY_FOR_PICKING, attributes(data), Optional.of(lines))) {
            tasks.create(TaskType.PICKING, source, event.id());
        }
    }

    /** Completes the picking whether it was started or not: the assignment is not a lock. */
    void picked(IncomingEvent event, FulfillmentOrderEvents.Picked data) {
        SourceRef source = source(data);
        boolean open = progress.apply(event, source, Stage.PICKED, attributes(data), Optional.empty());
        progress.complete(source, TaskType.PICKING, data.pickedAt(), data.pickedByUserId());
        if (open) {
            tasks.create(TaskType.PACKING, source, event.id());
        }
    }

    void packed(IncomingEvent event, FulfillmentOrderEvents.Packed data) {
        SourceRef source = source(data);
        progress.apply(event, source, Stage.PACKED, attributes(data), Optional.empty());
        progress.complete(source, TaskType.PACKING, data.packedAt(), data.packedByUserId());
    }

    /**
     * Cancels the open tasks, also a started one. An order without a warehouse was never ready for picking, so it
     * has no task and nothing can create one later; there is then no context row either (it needs a warehouse).
     */
    void cancelled(IncomingEvent event, FulfillmentOrderEvents.Cancelled data) {
        if (data.warehouseId() == null) {
            return;
        }
        SourceRef source = source(data);
        progress.apply(event, source, Stage.CANCELLED, attributes(data), Optional.empty());
        tasks.cancelOpen(source.type(), source.id(), data.cancelledAt(),
                data.reasonCode() != null ? data.reasonCode() : data.reason());
    }

    private static SourceRef source(FulfillmentOrderEvents.Order data) {
        return new SourceRef(SourceType.FULFILLMENT_ORDER, data.orderId(), data.orderNumber(), data.sellerId(),
                data.warehouseId());
    }

    private static Map<String, Object> attributes(FulfillmentOrderEvents.Order data) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("orderType", data.orderType().name());
        if (data.quarantineLotId() != null) {
            attributes.put("quarantineLotId", data.quarantineLotId().toString());
        }
        return attributes;
    }
}
