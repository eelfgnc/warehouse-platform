package com.wfp.inventory.reservation;

import static java.util.Objects.requireNonNull;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/**
 * The fields inventory reads from {@code fulfillment.FulfillmentOrderCreated.v1} and
 * {@code fulfillment.FulfillmentOrderReservationRetried.v1} (architecture/services/events.md). What can never be
 * applied fails here, so the event is dead-lettered without retries (UC-INVENTORY-014 E4, TL-9). A return order is
 * never reserved (BR-8), so its other fields are not checked.
 *
 * @param attempt only in the retry event
 */
record OrderToReserve(UUID orderId, UUID sellerId, OrderType orderType, List<Line> lines, String recipientCountry,
                      Integer attempt) {

    enum OrderType {
        STANDARD,
        RETURN_TO_SELLER
    }

    OrderToReserve {
        requireNonNull(orderId, "orderId");
        requireNonNull(orderType, "orderType");
        if (orderType == OrderType.STANDARD) {
            requireNonNull(sellerId, "sellerId");
            require(recipientCountry != null && recipientCountry.length() == 2, "recipientCountry");
            lines = List.copyOf(requireNonNull(lines, "lines"));
            require(!lines.isEmpty(), "lines is empty");
            require(lines.stream().map(Line::productId).distinct().count() == lines.size(), "a product is repeated");
            var lineIds = new HashSet<UUID>();
            require(lines.stream().allMatch(line -> lineIds.add(line.lineId())), "a lineId is repeated");
        }
    }

    record Line(UUID lineId, UUID productId, String sku, int quantity) {

        Line {
            requireNonNull(lineId, "lineId");
            requireNonNull(productId, "productId");
            // the length of the column: a longer value could never be stored
            require(sku != null && !sku.isBlank() && sku.length() <= 64, "sku");
            require(quantity > 0, "quantity must be positive");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
