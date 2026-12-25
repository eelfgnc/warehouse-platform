package com.wfp.inventory.occupancy;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.inventory.support.IntegrationTestBase;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Each of the three counts is served by an index on the location (UC-INVENTORY-020), so no migration is needed. */
class LocationOccupancyPlanTest extends IntegrationTestBase {

    @Autowired JdbcClient jdbc;

    @Test
    void theCountsUseTheLocationIndexes() {
        // 20 000 rows per table at 1 000 locations
        jdbc.sql("""
                WITH n AS (
                    SELECT gen_random_uuid() AS product, gen_random_uuid() AS seller,
                           md5('location' || (g % 1000))::uuid AS location
                    FROM generate_series(1, 20000) g),
                totals AS (INSERT INTO product_stock (product_id, seller_id) SELECT product, seller FROM n)
                INSERT INTO stock_item (id, seller_id, product_id, tracking_mode, warehouse_id, location_id, on_hand)
                SELECT gen_random_uuid(), seller, product, 'QUANTITY', gen_random_uuid(), location, 1 FROM n""")
                .update();
        jdbc.sql("""
                INSERT INTO inventory_unit (id, barcode, seller_id, product_id, warehouse_id, location_id, status,
                                            source_shipment_id)
                SELECT gen_random_uuid(), 'IUPLAN' || g, gen_random_uuid(), gen_random_uuid(), gen_random_uuid(),
                       md5('location' || (g % 1000))::uuid, 'AVAILABLE', gen_random_uuid()
                FROM generate_series(1, 20000) g""").update();
        jdbc.sql("""
                INSERT INTO quarantine_lot (id, lot_number, seller_id, product_id, sku, tracking_mode, warehouse_id,
                    location_id, quantity, source_type, source_shipment_id, source_shipment_number,
                    source_shipment_line_id)
                SELECT gen_random_uuid(), 'QL-' || lpad(nextval('quarantine_lot_number_seq')::text, 8, '0'),
                       gen_random_uuid(), gen_random_uuid(), 'MUG', 'QUANTITY', gen_random_uuid(),
                       md5('location' || (g % 1000))::uuid, 1, 'INSPECTION', gen_random_uuid(), 'IS-1',
                       gen_random_uuid()
                FROM generate_series(1, 20000) g""").update();
        executeAsOwner("ANALYZE stock_item, inventory_unit, quarantine_lot");

        String plan = String.join("\n", jdbc.sql("EXPLAIN " + LocationOccupancyRepository.COUNTS)
                .param("location", UUID.randomUUID()).query(String.class).list());

        assertThat(plan).contains("uq_stock_item_location_product", "ix_inventory_unit_location",
                "ix_lot_location_open").doesNotContain("Seq Scan");
    }
}
