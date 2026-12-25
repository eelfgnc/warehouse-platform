package com.wfp.warehouse.task.fulfillment;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * The parts of fulfillment's payloads (events.md) that open and close tasks; everything else is ignored, so no
 * recipient data can reach a task. A missing required field or an unknown enum value fails the mapping and
 * dead-letters the event (TL-9).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class FulfillmentOrderEvents {

    enum OrderType { STANDARD, RETURN_TO_SELLER }

    /** The common fields of every order event. {@code quarantineLotId} is set for return orders only. */
    interface Order {
        UUID orderId();

        String orderNumber();

        UUID sellerId();

        OrderType orderType();

        UUID quarantineLotId();

        UUID warehouseId();
    }

    record ReadyForPicking(UUID orderId, String orderNumber, UUID sellerId, OrderType orderType, UUID quarantineLotId,
                           UUID warehouseId, List<PickLine> pickList) implements Order {
        ReadyForPicking {
            require(orderId, orderNumber, sellerId, orderType);
            Objects.requireNonNull(warehouseId, "warehouseId");
            Objects.requireNonNull(pickList, "pickList");
        }
    }

    /** {@code units} are listed for serialized products only; only their number is kept. */
    record PickLine(UUID productId, String sku, String locationCode, Integer quantity, List<Unit> units) {
        PickLine {
            Objects.requireNonNull(productId, "productId");
            Objects.requireNonNull(sku, "sku");
            Objects.requireNonNull(locationCode, "locationCode");
            Objects.requireNonNull(quantity, "quantity");
        }
    }

    record Unit(UUID unitId) {
    }

    record Picked(UUID orderId, String orderNumber, UUID sellerId, OrderType orderType, UUID quarantineLotId,
                  UUID warehouseId, String pickedByUserId, Instant pickedAt) implements Order {
        Picked {
            require(orderId, orderNumber, sellerId, orderType);
            Objects.requireNonNull(warehouseId, "warehouseId");
            Objects.requireNonNull(pickedByUserId, "pickedByUserId");
            Objects.requireNonNull(pickedAt, "pickedAt");
        }
    }

    record Packed(UUID orderId, String orderNumber, UUID sellerId, OrderType orderType, UUID quarantineLotId,
                  UUID warehouseId, String packedByUserId, Instant packedAt) implements Order {
        Packed {
            require(orderId, orderNumber, sellerId, orderType);
            Objects.requireNonNull(warehouseId, "warehouseId");
            Objects.requireNonNull(packedByUserId, "packedByUserId");
            Objects.requireNonNull(packedAt, "packedAt");
        }
    }

    /**
     * {@code warehouseId} is absent for an order that never got a reservation. Staff cancellations carry
     * {@code reasonCode}, the seller's an optional {@code reason} (TL-33, TL-36).
     */
    record Cancelled(UUID orderId, String orderNumber, UUID sellerId, OrderType orderType, UUID quarantineLotId,
                     UUID warehouseId, String reason, String reasonCode, Instant cancelledAt) implements Order {
        Cancelled {
            require(orderId, orderNumber, sellerId, orderType);
            Objects.requireNonNull(cancelledAt, "cancelledAt");
        }
    }

    private static void require(UUID orderId, String orderNumber, UUID sellerId, OrderType orderType) {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(orderNumber, "orderNumber");
        Objects.requireNonNull(sellerId, "sellerId");
        Objects.requireNonNull(orderType, "orderType");
    }
}
