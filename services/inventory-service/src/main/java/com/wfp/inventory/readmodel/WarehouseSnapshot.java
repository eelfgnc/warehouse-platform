package com.wfp.inventory.readmodel;

import static java.util.Objects.requireNonNull;

import java.util.UUID;

/**
 * The warehouse fields inventory keeps, the same in {@code warehouse.Warehouse*.v1} events and in the backfill. Of the
 * address only the country is kept (preference for the recipient's country).
 */
record WarehouseSnapshot(UUID warehouseId, String code, String name, Address address, boolean active, long version) {

    WarehouseSnapshot {
        requireNonNull(warehouseId, "warehouseId");
        requireNonNull(code, "code");
        requireNonNull(name, "name");
        requireNonNull(address, "address");
    }

    record Address(String country) {

        Address {
            requireNonNull(country, "country");
        }
    }
}
