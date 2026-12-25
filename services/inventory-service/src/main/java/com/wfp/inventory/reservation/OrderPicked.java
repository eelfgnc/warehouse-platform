package com.wfp.inventory.reservation;

import static java.util.Objects.requireNonNull;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The fields inventory reads from {@code fulfillment.FulfillmentOrderPicked.v1} (architecture/services/events.md). A
 * missing field dead-letters the event without retries (TL-9).
 *
 * @param quarantineLotId the lot the goods come from; required for a return-to-seller order, else unused
 */
record OrderPicked(UUID orderId, UUID sellerId, OrderToReserve.OrderType orderType, UUID quarantineLotId,
                   List<Picked> picked, Instant pickedAt) {

    OrderPicked {
        requireNonNull(orderId, "orderId");
        requireNonNull(sellerId, "sellerId");
        requireNonNull(orderType, "orderType");
        if (orderType == OrderToReserve.OrderType.RETURN_TO_SELLER) {
            requireNonNull(quarantineLotId, "quarantineLotId");
        }
        picked = List.copyOf(requireNonNull(picked, "picked"));
        requireNonNull(pickedAt, "pickedAt");
    }

    /** What was taken from one location. {@code unitIds} is empty for products tracked by quantity. */
    record Picked(UUID productId, UUID locationId, int quantity, List<UUID> unitIds) {

        Picked {
            requireNonNull(productId, "productId");
            requireNonNull(locationId, "locationId");
            unitIds = List.copyOf(requireNonNull(unitIds, "unitIds"));
        }
    }
}
