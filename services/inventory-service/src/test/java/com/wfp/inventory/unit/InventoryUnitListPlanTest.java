package com.wfp.inventory.unit;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.inventory.support.IntegrationTestBase;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The seller's unit page is served by the indexes of the data model, not by reading every unit. */
class InventoryUnitListPlanTest extends IntegrationTestBase {

    @Autowired JdbcClient jdbc;

    @Test
    void aSellersPageUsesTheSellerAndBarcodeIndexes() {
        UUID seller = UUID.randomUUID();
        UUID product = UUID.randomUUID();
        // many units of other sellers, few of this one
        jdbc.sql("""
                        INSERT INTO inventory_unit (id, barcode, seller_id, product_id, warehouse_id, location_id,
                                                    status, source_shipment_id)
                        SELECT gen_random_uuid(), 'PL' || lpad(n::text, 10, '0'),
                               CASE WHEN n <= 20 THEN ?::uuid ELSE gen_random_uuid() END,
                               CASE WHEN n <= 20 THEN ?::uuid ELSE gen_random_uuid() END,
                               gen_random_uuid(), gen_random_uuid(), 'AVAILABLE', gen_random_uuid()
                        FROM generate_series(1, 20000) n""")
                .params(seller, product).update();
        executeAsOwner("ANALYZE inventory_unit");

        assertThat(plan(new InventoryUnitQueryRepository.Filter(seller, null, List.of(), null)))
                .contains("ix_inventory_unit_seller_product_status").doesNotContain("Seq Scan on inventory_unit");
        assertThat(plan(new InventoryUnitQueryRepository.Filter(seller, product, List.of(UnitStatus.AVAILABLE),
                null))).contains("ix_inventory_unit_seller_product_status");
        assertThat(plan(new InventoryUnitQueryRepository.Filter(seller, null, List.of(), "PL0000000001")))
                .contains("uq_inventory_unit_barcode");
    }

    private String plan(InventoryUnitQueryRepository.Filter filter) {
        var query = InventoryUnitQueryRepository.page(filter, InventoryUnitService.orderBy(null), 0, 20);
        return String.join("\n", jdbc.sql("EXPLAIN " + query.sql()).params(query.params()).query(String.class).list());
    }
}
