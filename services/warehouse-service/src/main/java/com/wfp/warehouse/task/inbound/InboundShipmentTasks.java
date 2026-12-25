package com.wfp.warehouse.task.inbound;

import com.wfp.warehouse.common.inbox.IncomingEvent;
import com.wfp.warehouse.task.SourceProgress;
import com.wfp.warehouse.task.SourceRef;
import com.wfp.warehouse.task.SourceType;
import com.wfp.warehouse.task.TaskLifecycleService;
import com.wfp.warehouse.task.TaskType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-WAREHOUSE-022. Replayed and out-of-order events are handled as {@link SourceProgress} describes.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
@RequiredArgsConstructor
class InboundShipmentTasks {

    /** Ordered: a later constant supersedes the earlier ones. */
    private enum Stage { SUBMITTED, RECEIVED, INSPECTED, COMPLETED, CANCELLED }

    private final TaskLifecycleService tasks;
    private final SourceProgress progress;

    void submitted(IncomingEvent event, InboundEvents.Submitted data) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("expectedArrivalDate", data.expectedArrivalDate());
        attributes.put("packageCount", data.packageCount());
        var lines = data.lines().stream()
                .map(l -> SourceProgress.line(l.productId(), l.sku(), l.expectedQuantity())).toList();
        SourceRef source = source(data);
        if (progress.apply(event, source, Stage.SUBMITTED, attributes, Optional.of(lines))) {
            tasks.create(TaskType.RECEIVING, source, event.id());
        }
    }

    void received(IncomingEvent event, InboundEvents.Received data) {
        var lines = data.lines().stream()
                .map(l -> SourceProgress.line(l.productId(), l.sku(), l.receivedQuantity())).toList();
        SourceRef source = source(data);
        boolean open = progress.apply(event, source, Stage.RECEIVED,
                Map.of("hasDiscrepancy", data.hasDiscrepancy()), Optional.of(lines));
        progress.complete(source, TaskType.RECEIVING, data.receivedAt(), data.receivedByUserId());
        if (open) {
            tasks.create(TaskType.INSPECTION, source, event.id());
        }
    }

    void inspected(IncomingEvent event, InboundEvents.Inspected data) {
        var lines = data.lines().stream()
                .map(l -> SourceProgress.line(l.productId(), l.sku(), l.acceptedQuantity())).toList();
        SourceRef source = source(data);
        boolean open = progress.apply(event, source, Stage.INSPECTED, Map.of(), Optional.of(lines));
        progress.complete(source, TaskType.INSPECTION, data.inspectedAt(), data.inspectedByUserId());
        boolean anythingAccepted = data.lines().stream().anyMatch(l -> l.acceptedQuantity() > 0);
        if (anythingAccepted && open) {
            tasks.create(TaskType.PUT_AWAY, source, event.id());
        }
    }

    void completed(IncomingEvent event, InboundEvents.Completed data) {
        SourceRef source = source(data);
        progress.apply(event, source, Stage.COMPLETED, Map.of(), Optional.empty());
        progress.complete(source, TaskType.PUT_AWAY, data.completedAt(), data.completedByUserId());
    }

    void cancelled(IncomingEvent event, InboundEvents.Cancelled data) {
        SourceRef source = source(data);
        progress.apply(event, source, Stage.CANCELLED, Map.of(), Optional.empty());
        tasks.cancelOpen(source.type(), source.id(), data.cancelledAt(),
                data.reasonCode() != null ? data.reasonCode() : data.reason());
    }

    private static SourceRef source(InboundEvents.Shipment data) {
        return new SourceRef(SourceType.INBOUND_SHIPMENT, data.shipmentId(), data.shipmentNumber(), data.sellerId(),
                data.warehouseId());
    }
}
