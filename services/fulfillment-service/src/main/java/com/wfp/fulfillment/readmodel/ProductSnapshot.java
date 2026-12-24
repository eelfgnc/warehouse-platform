package com.wfp.fulfillment.readmodel;

import static java.util.Objects.requireNonNull;

import java.time.Instant;
import java.util.UUID;

/**
 * The product fields fulfillment keeps, the same in {@code catalog.Product*.v1} events and in the backfill, except
 * that events carry {@code occurredAt} and the backfill {@code updatedAt}.
 */
record ProductSnapshot(UUID productId, UUID sellerId, String sku, String name, TrackingMode trackingMode,
                       boolean active, boolean trackingModeLocked, long version, Instant occurredAt,
                       Instant updatedAt) {

    ProductSnapshot {
        requireNonNull(productId, "productId");
        requireNonNull(sellerId, "sellerId");
        requireNonNull(sku, "sku");
        requireNonNull(name, "name");
        requireNonNull(trackingMode, "trackingMode");
        if (occurredAt == null) {
            requireNonNull(updatedAt, "occurredAt");
        }
    }

    /** Since when this state holds. */
    Instant sourceOccurredAt() {
        return occurredAt != null ? occurredAt : updatedAt;
    }
}
