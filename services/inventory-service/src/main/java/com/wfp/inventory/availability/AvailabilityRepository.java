package com.wfp.inventory.availability;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Reads only, and takes no locks itself (UC-INVENTORY-011 BR-1). The reservation calls {@link #reservableStock} after
 * locking the products, so both see stock by the same definition.
 */
@Repository
@RequiredArgsConstructor
public class AvailabilityRepository {

    record Product(UUID id, boolean active) {
    }

    /** Reservable stock of one product in one warehouse. */
    public record WarehouseStock(UUID warehouseId, UUID productId, long available) {
    }

    private final JdbcClient jdbc;

    /** Those of the given products that the read model knows as the seller's. */
    List<Product> products(UUID sellerId, Collection<UUID> productIds) {
        return jdbc.sql("""
                        SELECT product_id, active FROM product_summary
                        WHERE seller_id = :seller AND product_id IN (:ids)""")
                .param("seller", sellerId).param("ids", productIds)
                .query((row, n) -> new Product(row.getObject("product_id", UUID.class), row.getBoolean("active")))
                .list();
    }

    /** Only active {@code STORAGE} locations of active warehouses count (BR-2). */
    public List<WarehouseStock> reservableStock(UUID sellerId, Collection<UUID> productIds) {
        return jdbc.sql("""
                        SELECT s.warehouse_id, s.product_id, sum(s.available) AS available
                        FROM stock_item s
                        JOIN location_summary l ON l.location_id = s.location_id AND l.warehouse_id = s.warehouse_id
                        JOIN warehouse_summary w ON w.warehouse_id = s.warehouse_id
                        WHERE s.seller_id = :seller AND s.product_id IN (:ids)
                          AND l.active AND l.type = 'STORAGE' AND w.active
                        GROUP BY s.warehouse_id, s.product_id""")
                .param("seller", sellerId).param("ids", productIds)
                .query((row, n) -> new WarehouseStock(row.getObject("warehouse_id", UUID.class),
                        row.getObject("product_id", UUID.class), row.getLong("available")))
                .list();
    }
}
