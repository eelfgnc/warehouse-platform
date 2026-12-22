package com.wfp.inbound.readmodel;

import static java.util.Objects.requireNonNull;

import java.util.UUID;

/** The product fields inbound keeps, the same in {@code catalog.Product*.v1} events and in the backfill. */
record ProductSnapshot(UUID productId, UUID sellerId, String sku, String name, TrackingMode trackingMode,
                       boolean trackingModeLocked, boolean active, long version) {

    ProductSnapshot {
        requireNonNull(productId, "productId");
        requireNonNull(sellerId, "sellerId");
        requireNonNull(sku, "sku");
        requireNonNull(name, "name");
        requireNonNull(trackingMode, "trackingMode");
    }
}
