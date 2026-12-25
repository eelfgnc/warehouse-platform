package com.wfp.inventory.stock;

import static java.util.Objects.requireNonNull;

import com.wfp.inventory.readmodel.TrackingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The fields inventory reads from {@code inbound.InboundPutAwayRecorded.v1} (architecture/services/events.md). What
 * can never be applied fails here, so the event is dead-lettered without retries (UC-INVENTORY-013 validations, TL-9).
 */
public record PutAwayRecorded(UUID shipmentId, UUID sellerId, UUID warehouseId, List<Item> items, Instant recordedAt) {

    public PutAwayRecorded {
        requireNonNull(shipmentId, "shipmentId");
        requireNonNull(sellerId, "sellerId");
        requireNonNull(warehouseId, "warehouseId");
        requireNonNull(recordedAt, "recordedAt");
        items = List.copyOf(requireNonNull(items, "items"));
        require(!items.isEmpty(), "items is empty");
    }

    public record Item(UUID productId, TrackingMode trackingMode, UUID locationId, int quantity, List<Unit> units) {

        public Item {
            requireNonNull(productId, "productId");
            requireNonNull(trackingMode, "trackingMode");
            requireNonNull(locationId, "locationId");
            units = units == null ? List.of() : List.copyOf(units);
            require(quantity > 0, "quantity must be positive");
            require(units.size() == (trackingMode == TrackingMode.SERIALIZED ? quantity : 0),
                    "units do not match quantity and tracking mode");
        }
    }

    /** The lengths are those of the columns: a longer value could never be stored. */
    public record Unit(UUID unitId, String barcode, String manufacturerSerial) {

        public Unit {
            requireNonNull(unitId, "unitId");
            require(barcode != null && !barcode.isBlank() && barcode.length() <= 20, "barcode");
            require(manufacturerSerial == null || manufacturerSerial.length() <= 128, "manufacturerSerial");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
