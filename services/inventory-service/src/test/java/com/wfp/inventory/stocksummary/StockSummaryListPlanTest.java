package com.wfp.inventory.stocksummary;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.inventory.support.IntegrationTestBase;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The seller's summary page reads the seller's products by index, not every product. */
class StockSummaryListPlanTest extends IntegrationTestBase {

    @Autowired JdbcClient jdbc;

    @Test
    void aSellersPageUsesTheSellerIndex() {
        UUID seller = UUID.randomUUID();
        // many products of other sellers, few of this one
        jdbc.sql("""
                        INSERT INTO product_summary (product_id, seller_id, sku, name, tracking_mode, active,
                                                     tracking_mode_locked, source_version)
                        SELECT gen_random_uuid(), CASE WHEN n <= 20 THEN ?::uuid ELSE gen_random_uuid() END,
                               'PL-' || n, 'Plan product', 'QUANTITY', true, false, 1
                        FROM generate_series(1, 20000) n""")
                .param(seller).update();
        executeAsOwner("ANALYZE product_summary");

        var query = StockSummaryQueryRepository.page(
                new StockSummaryQueryRepository.Filter(seller, null, null, null),
                StockSummaryService.orderBy(null), 0, 20);
        String plan = String.join("\n",
                jdbc.sql("EXPLAIN " + query.sql()).params(query.params()).query(String.class).list());

        assertThat(plan).contains("ix_product_summary_seller_sku").doesNotContain("Seq Scan on product_summary");
    }
}
