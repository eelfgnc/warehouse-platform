package com.wfp.inventory.stockitem;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.inventory.common.security.WarehouseScope;
import com.wfp.inventory.support.IntegrationTestBase;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Each usual filter of the staff stock list is served by an index, not by reading every item. */
class StockItemListPlanTest extends IntegrationTestBase {

    @Autowired JdbcClient jdbc;

    @Test
    void theUsualFiltersUseAnIndex() {
        UUID seller = UUID.randomUUID();
        UUID product = UUID.randomUUID();
        UUID warehouse = UUID.randomUUID();
        UUID location = UUID.randomUUID();
        // many items of others, few that match
        jdbc.sql("""
                        WITH n AS (
                            SELECT CASE WHEN g <= 20 THEN ?::uuid ELSE gen_random_uuid() END AS seller,
                                   CASE WHEN g = 1 THEN ?::uuid ELSE gen_random_uuid() END AS product,
                                   CASE WHEN g <= 20 THEN ?::uuid ELSE gen_random_uuid() END AS warehouse,
                                   CASE WHEN g = 1 THEN ?::uuid ELSE gen_random_uuid() END AS location
                            FROM generate_series(1, 20000) g),
                        totals AS (
                            INSERT INTO product_stock (product_id, seller_id) SELECT product, seller FROM n)
                        INSERT INTO stock_item (id, seller_id, product_id, tracking_mode, warehouse_id, location_id,
                                                on_hand)
                        SELECT gen_random_uuid(), seller, product, 'QUANTITY', warehouse, location, 1 FROM n""")
                .params(seller, product, warehouse, location).update();
        executeAsOwner("ANALYZE stock_item");
        var all = WarehouseScope.UNRESTRICTED;

        assertUses("ix_stock_item_wh_product",
                new StockItemQueryRepository.Filter(null, null, null, null, false, WarehouseScope.of(List.of(warehouse))));
        assertUses("ix_stock_item_wh_product",
                new StockItemQueryRepository.Filter(warehouse, null, null, null, false, all));
        assertUses("uq_stock_item_location_product",
                new StockItemQueryRepository.Filter(null, location, null, null, false, all));
        assertUses("ix_stock_item_product",
                new StockItemQueryRepository.Filter(null, null, product, null, false, all));
        assertUses("ix_stock_item_seller_product_wh",
                new StockItemQueryRepository.Filter(null, null, null, seller, false, all));
    }

    private void assertUses(String index, StockItemQueryRepository.Filter filter) {
        var query = StockItemQueryRepository.page(filter, StockItemService.orderBy(null), 0, 20);
        String plan = String.join("\n",
                jdbc.sql("EXPLAIN " + query.sql()).params(query.params()).query(String.class).list());
        assertThat(plan).contains(index).doesNotContain("Seq Scan on stock_item");
    }
}
