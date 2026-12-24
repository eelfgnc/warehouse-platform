package com.wfp.inventory.reservation;

import static java.util.Objects.requireNonNull;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The fields inventory reads from {@code fulfillment.FulfillmentOrderPacked.v1} (architecture/services/events.md). A
 * missing field dead-letters the event without retries (TL-9).
 *
 * @param unitIds the serialized units of the order; empty if it has none
 */
record OrderPacked(UUID orderId, UUID sellerId, OrderToReserve.OrderType orderType, List<UUID> unitIds,
                    Instant packedAt) {

    OrderPacked {
        requireNonNull(orderId, "orderId");
        requireNonNull(sellerId, "sellerId");
        requireNonNull(orderType, "orderType");
        unitIds = List.copyOf(requireNonNull(unitIds, "unitIds"));
        requireNonNull(packedAt, "packedAt");
    }
}
