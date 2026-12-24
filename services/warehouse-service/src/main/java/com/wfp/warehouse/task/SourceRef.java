package com.wfp.warehouse.task;

import java.util.UUID;

/** What a task is about: the shipment, order or lot, as the creating event describes it. */
public record SourceRef(SourceType type, UUID id, String number, UUID sellerId, UUID warehouseId) {
}
