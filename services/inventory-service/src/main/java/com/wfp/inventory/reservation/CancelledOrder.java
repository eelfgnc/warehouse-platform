package com.wfp.inventory.reservation;

import static java.util.Objects.requireNonNull;

import java.util.UUID;

/**
 * The fields inventory reads from {@code fulfillment.FulfillmentOrderCancelled.v1} (architecture/services/events.md).
 * The release is decided by the reservation alone, so the other fields of the event are not mapped. A missing field
 * dead-letters the event without retries (TL-9).
 */
record CancelledOrder(UUID orderId, UUID sellerId) {

    CancelledOrder {
        requireNonNull(orderId, "orderId");
        requireNonNull(sellerId, "sellerId");
    }
}
