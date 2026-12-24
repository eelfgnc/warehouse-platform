package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.fulfillment.support.IntegrationTestBase;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * UC-FULFILLMENT-009: the staff list uses the indexes of the data model with many orders. The plans are those of the
 * statement the service runs: 20 000 orders of 50 warehouses and 200 sellers.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StaffOrderListPlanTest extends IntegrationTestBase {

    private static final String MARK = "PLAN-";

    @Autowired JdbcClient jdbc;

    private final UUID warehouse = id("warehouse", 7);
    private final UUID seller = id("seller", 7);

    @BeforeAll
    void seed() {
        executeAsOwner("""
                INSERT INTO fulfillment_order (id, order_number, seller_id, order_type, status, warehouse_id,
                    external_order_reference, ready_for_picking_at, created_at, created_by)
                SELECT md5('plan-order' || n)::uuid, 'FO-' || (90000000 + n),
                    md5('seller' || (n % 200))::uuid, 'STANDARD',
                    CASE n % 10 WHEN 0 THEN 'PICKING' ELSE 'READY_FOR_PICKING' END,
                    md5('warehouse' || (n % 50))::uuid, 'PLAN-' || n, now(),
                    now() - n * interval '1 second', md5('user')::uuid
                FROM generate_series(1, 20000) n;
                INSERT INTO fulfillment_order_recipient (order_id, seller_id, name, phone, email, address_line1, city,
                    country)
                SELECT id, seller_id, 'Testy', '+15550100199', 't@example.test', '1 Lane', 'Town', 'US'
                FROM fulfillment_order WHERE external_order_reference LIKE 'PLAN-%';
                INSERT INTO fulfillment_order_line (id, order_id, seller_id, line_no, product_id, sku, product_name,
                    tracking_mode, quantity)
                SELECT gen_random_uuid(), id, seller_id, 1, gen_random_uuid(), 'S', 'Mug', 'QUANTITY', 1
                FROM fulfillment_order WHERE external_order_reference LIKE 'PLAN-%';
                ANALYZE fulfillment_order, fulfillment_order_recipient, fulfillment_order_line;
                """);
    }

    @AfterAll
    void remove() {
        jdbc.sql("DELETE FROM fulfillment_order WHERE external_order_reference LIKE ?").param(MARK + "%").update();
    }

    @Test
    void theWorkListOfAWarehouseUsesItsIndex() {
        String plan = plan(filter(null, List.of(OrderStatus.PICKING), null, Set.of(warehouse)));

        assertThat(plan).contains("ix_fo_warehouse_status_created");
        assertNoScanOfAWholeTable(plan);
    }

    @Test
    void severalWarehousesWithoutStatusUseTheSameIndex() {
        String plan = plan(filter(null, null, null, Set.of(warehouse, id("warehouse", 8))));

        assertThat(plan).contains("ix_fo_warehouse_status_created");
        assertNoScanOfAWholeTable(plan);
    }

    @Test
    void theAdminListByStatusUsesTheStatusIndex() {
        String plan = plan(filter(null, List.of(OrderStatus.PICKING), null, null));

        assertThat(plan).contains("ix_fo_status_created");
        assertNoScanOfAWholeTable(plan);
    }

    @Test
    void aSellerFilterUsesASellerIndex() {
        String plan = plan(filter(seller, null, null, null));

        assertThat(plan).containsAnyOf("ix_fo_seller_created", "ix_fo_seller_status_created");
        assertNoScanOfAWholeTable(plan);
    }

    @Test
    void theSearchUsesTheNumberAndReferenceIndexes() {
        String plan = plan(filter(null, null, "PLAN-77", null));

        assertThat(plan).contains("uq_fulfillment_order_number", "ix_fo_external_ref_global");
        assertNoScanOfAWholeTable(plan);
    }

    private static OrderQueryRepository.StaffFilter filter(UUID sellerId, List<OrderStatus> statuses, String search,
                                                           Set<UUID> warehouses) {
        return new OrderQueryRepository.StaffFilter(sellerId, statuses, null, search, warehouses);
    }

    private String plan(OrderQueryRepository.StaffFilter filter) {
        var query = OrderQueryRepository.staffPage(filter, false, 0, 20);
        return String.join("\n", jdbc.sql("EXPLAIN " + query.sql()).params(query.params()).query(String.class)
                .list());
    }

    private static void assertNoScanOfAWholeTable(String plan) {
        assertThat(plan).doesNotContain("Seq Scan");
    }

    private UUID id(String kind, int n) {
        // as md5('<kind><n>')::uuid in the seed
        try {
            var md5 = java.security.MessageDigest.getInstance("MD5").digest((kind + n).getBytes());
            var buffer = java.nio.ByteBuffer.wrap(md5);
            return new UUID(buffer.getLong(), buffer.getLong());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
