package com.wfp.inventory.reservation;

import static java.util.Objects.requireNonNull;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The fields inventory reads from {@code fulfillment.FulfillmentOrderShipped.v1} (architecture/services/events.md). A
 * missing field dead-letters the event without retries (TL-9).
 *
 * @param quarantineLotId the returned lot; required, like the carrier and tracking number, for a return-to-seller
 *                        order, else unused
 * @param unitIds         the serialized units of the order; empty if it has none
 */
record OrderShipped(UUID orderId, UUID sellerId, OrderToReserve.OrderType orderType, UUID quarantineLotId,
                    String carrier, String trackingNumber, List<UUID> unitIds, Instant shippedAt) {

    OrderShipped {
        requireNonNull(orderId, "orderId");
        requireNonNull(sellerId, "sellerId");
        requireNonNull(orderType, "orderType");
        if (orderType == OrderToReserve.OrderType.RETURN_TO_SELLER) {
            requireNonNull(quarantineLotId, "quarantineLotId");
            requireNonNull(carrier, "carrier");
            requireNonNull(trackingNumber, "trackingNumber");
        }
        unitIds = List.copyOf(requireNonNull(unitIds, "unitIds"));
        requireNonNull(shippedAt, "shippedAt");
    }
}
