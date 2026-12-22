package com.wfp.inbound.readmodel;

import static java.util.Objects.requireNonNull;

import java.time.Instant;
import java.util.UUID;

/**
 * The warehouse fields inbound keeps, the same in {@code warehouse.Warehouse*.v1} events and in the backfill, except
 * that only events carry {@code occurredAt}.
 */
record WarehouseSnapshot(UUID warehouseId, String code, String name, Address address, String timeZone,
                         boolean defaultForInbound, boolean active, long version, Instant occurredAt) {

    WarehouseSnapshot {
        requireNonNull(warehouseId, "warehouseId");
        requireNonNull(code, "code");
        requireNonNull(name, "name");
        requireNonNull(address, "address");
        requireNonNull(timeZone, "timeZone");
    }

    record Address(String line1, String line2, String city, String postalCode, String region, String country) {

        Address {
            requireNonNull(line1, "line1");
            requireNonNull(city, "city");
            requireNonNull(country, "country");
        }
    }
}
