package com.wfp.fulfillment.order;

import static java.util.Objects.requireNonNull;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * What is read from {@code inventory.InventoryReserved.v1} and {@code inventory.InventoryReservationFailed.v1}
 * (architecture/services/events.md). A missing field or an unknown enum value fails the mapping, so the event is
 * dead-lettered without retries (TL-9); so does a value that does not fit its column. What has to be compared with
 * the order is checked by {@link ReservationResultService}.
 */
final class ReservationResult {

    private ReservationResult() {
    }

    record Reserved(UUID reservationId, UUID fulfillmentOrderId, UUID sellerId, UUID warehouseId,
                    List<Allocation> allocations, Instant reservedAt) {

        Reserved {
            requireNonNull(reservationId, "reservationId");
            requireNonNull(fulfillmentOrderId, "fulfillmentOrderId");
            requireNonNull(sellerId, "sellerId");
            requireNonNull(warehouseId, "warehouseId");
            allocations = List.copyOf(requireNonNull(allocations, "allocations"));
            requireNonNull(reservedAt, "reservedAt");
        }
    }

    record Allocation(UUID productId, String sku, UUID locationId, String locationCode, Integer quantity,
                      List<Unit> units) {

        Allocation {
            requireNonNull(productId, "productId");
            requireText(sku, 64, "sku");
            requireNonNull(locationId, "locationId");
            requireText(locationCode, 64, "locationCode");
            require(requireNonNull(quantity, "quantity") > 0, "quantity");
            units = units == null ? List.of() : List.copyOf(units);
        }
    }

    record Unit(UUID unitId, String barcode, String manufacturerSerial) {

        Unit {
            requireNonNull(unitId, "unitId");
            requireText(barcode, 64, "barcode");
            require(manufacturerSerial == null || manufacturerSerial.length() <= 100, "manufacturerSerial");
        }
    }

    enum FailureReason {
        INSUFFICIENT_STOCK,
        PRODUCT_INACTIVE
    }

    enum ShortageReason {
        INSUFFICIENT_STOCK,
        NOT_IN_SINGLE_WAREHOUSE,
        PRODUCT_INACTIVE
    }

    record Failed(UUID fulfillmentOrderId, UUID sellerId, FailureReason reason, List<Shortage> shortages,
                  Instant failedAt) {

        Failed {
            requireNonNull(fulfillmentOrderId, "fulfillmentOrderId");
            requireNonNull(sellerId, "sellerId");
            requireNonNull(reason, "reason");
            shortages = List.copyOf(requireNonNull(shortages, "shortages"));
            require(!shortages.isEmpty(), "shortages");
            requireNonNull(failedAt, "failedAt");
        }
    }

    record Shortage(UUID productId, Integer requested, Long availableTotal, ShortageReason reason) {

        Shortage {
            requireNonNull(productId, "productId");
            requireNonNull(requested, "requested");
            requireNonNull(availableTotal, "availableTotal");
            requireNonNull(reason, "reason");
        }
    }

    private static void requireText(String value, int maxLength, String field) {
        require(value != null && !value.isBlank() && value.length() <= maxLength, field);
    }

    private static void require(boolean condition, String field) {
        if (!condition) {
            throw new IllegalArgumentException(field);
        }
    }
}
