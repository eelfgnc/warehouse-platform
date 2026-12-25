package com.wfp.warehouse.task.quarantine;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * The parts of inventory's quarantine lot payloads (events.md) that open and close tasks. The return recipient of a
 * decision is deliberately not mapped: it is never stored here (UC-WAREHOUSE-024 BR-1). A missing required field or
 * an unknown enum value dead-letters the event (TL-9).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class QuarantineLotEvents {

    enum Decision { DISPOSE, RETURN_TO_SELLER }

    enum TrackingMode { QUANTITY, SERIALIZED }

    /** The common lot fields. {@code sourceShipmentNumber} is set for lots from an inspection only. */
    interface Lot {
        UUID lotId();

        String lotNumber();

        UUID sellerId();

        UUID warehouseId();

        String locationCode();

        UUID productId();

        String sku();

        TrackingMode trackingMode();

        Integer quantity();

        List<Unit> units();

        String sourceShipmentNumber();
    }

    record Unit(UUID unitId) {
    }

    record Decided(UUID lotId, String lotNumber, UUID sellerId, UUID warehouseId, String locationCode, UUID productId,
                   String sku, TrackingMode trackingMode, Integer quantity, List<Unit> units,
                   String sourceShipmentNumber, Decision decision) implements Lot {
        Decided {
            require(lotId, lotNumber, sellerId, warehouseId);
            requireGoods(locationCode, productId, sku, trackingMode, quantity);
            Objects.requireNonNull(decision, "decision");
        }
    }

    record Disposed(UUID lotId, String lotNumber, UUID sellerId, UUID warehouseId, String locationCode,
                    UUID productId, String sku, TrackingMode trackingMode, Integer quantity, List<Unit> units,
                    String sourceShipmentNumber, String disposedByUserId, Instant disposedAt) implements Lot {
        Disposed {
            require(lotId, lotNumber, sellerId, warehouseId);
            requireGoods(locationCode, productId, sku, trackingMode, quantity);
            Objects.requireNonNull(disposedByUserId, "disposedByUserId");
            Objects.requireNonNull(disposedAt, "disposedAt");
        }
    }

    private static void require(UUID lotId, String lotNumber, UUID sellerId, UUID warehouseId) {
        Objects.requireNonNull(lotId, "lotId");
        Objects.requireNonNull(lotNumber, "lotNumber");
        Objects.requireNonNull(sellerId, "sellerId");
        Objects.requireNonNull(warehouseId, "warehouseId");
    }

    private static void requireGoods(String locationCode, UUID productId, String sku, TrackingMode trackingMode,
                                     Integer quantity) {
        Objects.requireNonNull(locationCode, "locationCode");
        Objects.requireNonNull(productId, "productId");
        Objects.requireNonNull(sku, "sku");
        Objects.requireNonNull(trackingMode, "trackingMode");
        Objects.requireNonNull(quantity, "quantity");
    }
}
