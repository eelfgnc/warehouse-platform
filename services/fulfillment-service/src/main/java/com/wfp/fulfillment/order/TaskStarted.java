package com.wfp.fulfillment.order;

import static java.util.Objects.requireNonNull;

import java.time.Instant;
import java.util.UUID;

/**
 * What is read from {@code warehouse.TaskStarted.v1} (architecture/services/events.md). The task and source types
 * stay text on purpose: only one combination matters here, so a type added later is ignored like the others instead
 * of being dead-lettered.
 */
record TaskStarted(UUID taskId, String taskType, UUID warehouseId, UUID sellerId, String sourceType, UUID sourceId,
                   UUID startedByUserId, Instant startedAt) {

    TaskStarted {
        requireNonNull(taskId, "taskId");
        requireNonNull(taskType, "taskType");
        requireNonNull(warehouseId, "warehouseId");
        requireNonNull(sellerId, "sellerId");
        requireNonNull(sourceType, "sourceType");
        requireNonNull(sourceId, "sourceId");
        requireNonNull(startedByUserId, "startedByUserId");
        requireNonNull(startedAt, "startedAt");
    }

    boolean isPickingOfAnOrder() {
        return "PICKING".equals(taskType) && "FULFILLMENT_ORDER".equals(sourceType);
    }
}
