package com.wfp.inbound.readmodel;

import static java.util.Objects.requireNonNull;

import java.util.UUID;

/** The location fields inbound keeps, the same in {@code warehouse.Location*.v1} events and in the backfill. */
record LocationSnapshot(UUID locationId, UUID warehouseId, String code, LocationType type, boolean active,
                        long version) {

    LocationSnapshot {
        requireNonNull(locationId, "locationId");
        requireNonNull(warehouseId, "warehouseId");
        requireNonNull(code, "code");
        requireNonNull(type, "type");
    }
}
