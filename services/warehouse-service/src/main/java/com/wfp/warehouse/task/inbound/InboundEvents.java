package com.wfp.warehouse.task.inbound;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * The parts of inbound's payloads (events.md) that open and close tasks; everything else is ignored. A missing
 * required field fails the mapping and dead-letters the event (TL-9).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class InboundEvents {

    /** The common fields of every shipment event. */
    interface Shipment {
        UUID shipmentId();

        String shipmentNumber();

        UUID sellerId();

        UUID warehouseId();
    }

    record Submitted(UUID shipmentId, String shipmentNumber, UUID sellerId, UUID warehouseId,
                     String expectedArrivalDate, Integer packageCount, List<ExpectedLine> lines) implements Shipment {
        Submitted {
            require(shipmentId, shipmentNumber, sellerId, warehouseId);
            Objects.requireNonNull(expectedArrivalDate, "expectedArrivalDate");
            Objects.requireNonNull(packageCount, "packageCount");
            Objects.requireNonNull(lines, "lines");
        }
    }

    record ExpectedLine(UUID productId, String sku, Integer expectedQuantity) {
        ExpectedLine {
            requireLine(productId, sku, expectedQuantity);
        }
    }

    record Received(UUID shipmentId, String shipmentNumber, UUID sellerId, UUID warehouseId,
                    Boolean hasDiscrepancy, List<ReceivedLine> lines, String receivedByUserId,
                    Instant receivedAt) implements Shipment {
        Received {
            require(shipmentId, shipmentNumber, sellerId, warehouseId);
            Objects.requireNonNull(hasDiscrepancy, "hasDiscrepancy");
            Objects.requireNonNull(lines, "lines");
            Objects.requireNonNull(receivedByUserId, "receivedByUserId");
            Objects.requireNonNull(receivedAt, "receivedAt");
        }
    }

    record ReceivedLine(UUID productId, String sku, Integer receivedQuantity) {
        ReceivedLine {
            requireLine(productId, sku, receivedQuantity);
        }
    }

    record Inspected(UUID shipmentId, String shipmentNumber, UUID sellerId, UUID warehouseId,
                     List<InspectedLine> lines, String inspectedByUserId, Instant inspectedAt) implements Shipment {
        Inspected {
            require(shipmentId, shipmentNumber, sellerId, warehouseId);
            Objects.requireNonNull(lines, "lines");
            Objects.requireNonNull(inspectedByUserId, "inspectedByUserId");
            Objects.requireNonNull(inspectedAt, "inspectedAt");
        }
    }

    record InspectedLine(UUID productId, String sku, Integer acceptedQuantity) {
        InspectedLine {
            requireLine(productId, sku, acceptedQuantity);
        }
    }

    /** {@code completedByUserId} is absent if the inspection accepted nothing. */
    record Completed(UUID shipmentId, String shipmentNumber, UUID sellerId, UUID warehouseId,
                     String completedByUserId, Instant completedAt) implements Shipment {
        Completed {
            require(shipmentId, shipmentNumber, sellerId, warehouseId);
            Objects.requireNonNull(completedAt, "completedAt");
        }
    }

    /** Staff cancellations carry {@code reasonCode}, the seller's an optional {@code reason} (TL-33). */
    record Cancelled(UUID shipmentId, String shipmentNumber, UUID sellerId, UUID warehouseId, String reason,
                     String reasonCode, Instant cancelledAt) implements Shipment {
        Cancelled {
            require(shipmentId, shipmentNumber, sellerId, warehouseId);
            Objects.requireNonNull(cancelledAt, "cancelledAt");
        }
    }

    private static void require(UUID shipmentId, String shipmentNumber, UUID sellerId, UUID warehouseId) {
        Objects.requireNonNull(shipmentId, "shipmentId");
        Objects.requireNonNull(shipmentNumber, "shipmentNumber");
        Objects.requireNonNull(sellerId, "sellerId");
        Objects.requireNonNull(warehouseId, "warehouseId");
    }

    private static void requireLine(UUID productId, String sku, Integer quantity) {
        Objects.requireNonNull(productId, "productId");
        Objects.requireNonNull(sku, "sku");
        Objects.requireNonNull(quantity, "quantity");
    }
}
