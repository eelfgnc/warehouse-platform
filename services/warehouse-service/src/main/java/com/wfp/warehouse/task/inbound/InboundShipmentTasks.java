package com.wfp.warehouse.task.inbound;

import com.wfp.warehouse.common.inbox.IncomingEvent;
import com.wfp.warehouse.common.inbox.NonRetryableEventException;
import com.wfp.warehouse.task.SourceContextRepository;
import com.wfp.warehouse.task.SourceRef;
import com.wfp.warehouse.task.SourceType;
import com.wfp.warehouse.task.TaskLifecycleService;
import com.wfp.warehouse.task.TaskType;
import com.wfp.warehouse.warehouse.WarehouseService;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-WAREHOUSE-022. The events of a shipment normally arrive in order, but a dead-lettered one can be replayed
 * later. The stored status of the shipment therefore only moves forward, a late event still closes its own task,
 * and no task is opened for work that the shipment has already passed.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
@RequiredArgsConstructor
class InboundShipmentTasks {

    /** Ordered: a later constant supersedes the earlier ones. */
    private enum Stage { SUBMITTED, RECEIVED, INSPECTED, COMPLETED, CANCELLED }

    private final TaskLifecycleService tasks;
    private final SourceContextRepository context;
    private final WarehouseService warehouses;

    void submitted(IncomingEvent event, InboundEvents.Submitted data) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("expectedArrivalDate", data.expectedArrivalDate());
        attributes.put("packageCount", data.packageCount());
        var lines = data.lines().stream()
                .map(l -> line(l.productId(), l.sku(), l.expectedQuantity())).toList();
        SourceRef source = source(data);
        Stage before = apply(event, source, Stage.SUBMITTED, attributes, Optional.of(lines));
        if (notPast(before, Stage.SUBMITTED)) {
            tasks.create(TaskType.RECEIVING, source, event.id());
        }
    }

    void received(IncomingEvent event, InboundEvents.Received data) {
        var lines = data.lines().stream()
                .map(l -> line(l.productId(), l.sku(), l.receivedQuantity())).toList();
        SourceRef source = source(data);
        Stage before = apply(event, source, Stage.RECEIVED,
                Map.of("hasDiscrepancy", data.hasDiscrepancy()), Optional.of(lines));
        complete(source, TaskType.RECEIVING, data.receivedAt(), data.receivedByUserId());
        if (notPast(before, Stage.RECEIVED)) {
            tasks.create(TaskType.INSPECTION, source, event.id());
        }
    }

    void inspected(IncomingEvent event, InboundEvents.Inspected data) {
        var lines = data.lines().stream()
                .map(l -> line(l.productId(), l.sku(), l.acceptedQuantity())).toList();
        SourceRef source = source(data);
        Stage before = apply(event, source, Stage.INSPECTED, Map.of(), Optional.of(lines));
        complete(source, TaskType.INSPECTION, data.inspectedAt(), data.inspectedByUserId());
        boolean anythingAccepted = data.lines().stream().anyMatch(l -> l.acceptedQuantity() > 0);
        if (anythingAccepted && notPast(before, Stage.INSPECTED)) {
            tasks.create(TaskType.PUT_AWAY, source, event.id());
        }
    }

    void completed(IncomingEvent event, InboundEvents.Completed data) {
        SourceRef source = source(data);
        apply(event, source, Stage.COMPLETED, Map.of(), Optional.empty());
        complete(source, TaskType.PUT_AWAY, data.completedAt(), data.completedByUserId());
    }

    void cancelled(IncomingEvent event, InboundEvents.Cancelled data) {
        SourceRef source = source(data);
        apply(event, source, Stage.CANCELLED, Map.of(), Optional.empty());
        tasks.cancelOpen(source.type(), source.id(), data.cancelledAt(),
                data.reasonCode() != null ? data.reasonCode() : data.reason());
    }

    /**
     * Checks the event, locks the context of the shipment and writes the event into it.
     *
     * @return the stage the shipment had before, null if nothing was known about it
     */
    private Stage apply(IncomingEvent event, SourceRef source, Stage stage, Map<String, Object> attributes,
                        Optional<List<Map<String, Object>>> lines) {
        if (event.time() == null) {
            throw new NonRetryableEventException("Event " + event.id() + " has no time");
        }
        // first in the lock order; this service owns the warehouses and never deletes them
        try {
            warehouses.lockForTasks(source.warehouseId());
        } catch (NoSuchElementException e) {
            throw new NonRetryableEventException("Event " + event.id() + " names an unknown warehouse", e);
        }
        var stored = context.lock(source, event.time());
        Stage before = stored.status() == null ? null : Stage.valueOf(stored.status());
        Stage after = notPast(before, stage) ? stage : before;
        context.update(source, stored, after.name(), event.time(), attributes, lines);
        return before;
    }

    private void complete(SourceRef source, TaskType type, Instant at, String by) {
        try {
            tasks.complete(source.type(), source.id(), type, at, by);
        } catch (IllegalArgumentException e) {
            throw new NonRetryableEventException("Invalid actor in an event of shipment " + source.id(), e);
        }
    }

    private static boolean notPast(Stage before, Stage stage) {
        return before == null || before.compareTo(stage) <= 0;
    }

    private static SourceRef source(InboundEvents.Shipment data) {
        return new SourceRef(SourceType.INBOUND_SHIPMENT, data.shipmentId(), data.shipmentNumber(), data.sellerId(),
                data.warehouseId());
    }

    private static Map<String, Object> line(UUID productId, String sku, int quantity) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("productId", productId.toString());
        line.put("sku", sku);
        line.put("quantity", quantity);
        return line;
    }
}
