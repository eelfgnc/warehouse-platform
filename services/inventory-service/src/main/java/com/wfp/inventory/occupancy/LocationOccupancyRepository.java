package com.wfp.inventory.occupancy;

import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads only, and takes no locks (UC-INVENTORY-020 BR-1). */
@Repository
@RequiredArgsConstructor
class LocationOccupancyRepository {

    /**
     * One statement, so the three counts see the same snapshot. Each is served by an index on the location:
     * {@code uq_stock_item_location_product}, {@code ix_inventory_unit_location} and {@code ix_lot_location_open},
     * whose condition the status list repeats.
     */
    static final String COUNTS = """
            SELECT (SELECT count(*) FROM stock_item
                    WHERE location_id = :location AND on_hand > 0) AS stock_items,
                   (SELECT count(*) FROM inventory_unit
                    WHERE location_id = :location) AS units,
                   (SELECT count(*) FROM quarantine_lot
                    WHERE location_id = :location
                      AND status IN ('AWAITING_DECISION', 'DISPOSAL_REQUESTED', 'RETURN_REQUESTED')
                      AND (status <> 'RETURN_REQUESTED' OR return_picked_at IS NULL)) AS lots""";

    record Counts(long stockItems, long units, long lots) {
    }

    private final JdbcClient jdbc;

    /** The warehouse of the location, or empty if the read model does not know the location. */
    Optional<UUID> warehouseOf(UUID locationId) {
        return jdbc.sql("SELECT warehouse_id FROM location_summary WHERE location_id = ?")
                .param(locationId).query(UUID.class).optional();
    }

    Counts counts(UUID locationId) {
        return jdbc.sql(COUNTS).param("location", locationId)
                .query((row, n) -> new Counts(row.getLong("stock_items"), row.getLong("units"), row.getLong("lots")))
                .single();
    }
}
