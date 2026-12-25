package com.wfp.inventory.unit;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.inventory.common.security.WarehouseScope;
import com.wfp.inventory.support.IntegrationTestBase;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Each usual filter of the staff unit list is served by an index, not by reading every unit. */
class StaffInventoryUnitListPlanTest extends IntegrationTestBase {

    @Autowired JdbcClient jdbc;

    @Test
    void theUsualFiltersUseAnIndex() {
        UUID seller = UUID.randomUUID();
        UUID product = UUID.randomUUID();
        UUID warehouse = UUID.randomUUID();
        UUID location = UUID.randomUUID();
        // many units of others, few that match
        jdbc.sql("""
                        INSERT INTO inventory_unit (id, barcode, seller_id, product_id, warehouse_id, location_id,
                                                    status, source_shipment_id)
                        SELECT gen_random_uuid(), 'SP' || lpad(n::text, 10, '0'),
                               CASE WHEN n <= 20 THEN ?::uuid ELSE gen_random_uuid() END,
                               CASE WHEN n <= 20 THEN ?::uuid ELSE gen_random_uuid() END,
                               CASE WHEN n <= 20 THEN ?::uuid ELSE gen_random_uuid() END,
                               CASE WHEN n <= 20 THEN ?::uuid ELSE gen_random_uuid() END,
                               'AVAILABLE', gen_random_uuid()
                        FROM generate_series(1, 20000) n""")
                .params(seller, product, warehouse, location).update();
        executeAsOwner("ANALYZE inventory_unit");
        var all = WarehouseScope.UNRESTRICTED;
        var own = WarehouseScope.of(List.of(warehouse));

        assertUses("ix_inventory_unit_wh_status", filter(null, null, null, null, null, own));
        assertUses("ix_inventory_unit_wh_status", filter(null, null, null, warehouse, null, all));
        assertUses("ix_inventory_unit_product", filter(null, product, null, null, null, all));
        assertUses("ix_inventory_unit_location", filter(null, null, null, null, location, all));
        assertUses("ix_inventory_unit_seller_product_status", filter(seller, null, null, null, null, all));
        assertUses("uq_inventory_unit_barcode", filter(null, null, "SP0000000001", null, null, own));
    }

    private static InventoryUnitQueryRepository.Filter filter(UUID seller, UUID product, String barcode,
                                                              UUID warehouse, UUID location, WarehouseScope scope) {
        return new InventoryUnitQueryRepository.Filter(seller, product, List.of(), barcode, warehouse, location,
                scope);
    }

    private void assertUses(String index, InventoryUnitQueryRepository.Filter filter) {
        var query = InventoryUnitQueryRepository.staffPage(filter, InventoryUnitService.orderBy(null), 0, 20);
        String plan = String.join("\n",
                jdbc.sql("EXPLAIN " + query.sql()).params(query.params()).query(String.class).list());
        assertThat(plan).contains(index).doesNotContain("Seq Scan on inventory_unit");
    }
}
