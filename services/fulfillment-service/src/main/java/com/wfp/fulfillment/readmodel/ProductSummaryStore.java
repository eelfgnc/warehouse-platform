package com.wfp.fulfillment.readmodel;

import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The local copy of catalog's products (UC-FULFILLMENT-013). A row changes only if the snapshot has a higher
 * {@code version} than the stored one, so events and backfill may arrive in any order. Rows are never deleted.
 */
@Repository
@RequiredArgsConstructor
public class ProductSummaryStore {

    private final JdbcClient jdbc;

    /**
     * The seller's own products among {@code productIds}, active or not. An ID that is unknown or belongs to another
     * seller is not in the result, so the caller cannot tell the two apart (UC-FULFILLMENT-001 E6).
     */
    public List<ProductSummary> findOwn(UUID sellerId, Collection<UUID> productIds) {
        if (productIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT product_id, sku, name, tracking_mode, active FROM product_summary
                        WHERE seller_id = :seller AND product_id IN (:ids)
                        """)
                .param("seller", sellerId)
                .param("ids", productIds)
                .query((row, number) -> new ProductSummary(row.getObject("product_id", UUID.class),
                        row.getString("sku"), row.getString("name"),
                        TrackingMode.valueOf(row.getString("tracking_mode")), row.getBoolean("active")))
                .list();
    }

    /** @return whether the row was written */
    boolean save(ProductSnapshot p) {
        return jdbc.sql("""
                        INSERT INTO product_summary AS t (product_id, seller_id, sku, name, tracking_mode, active,
                                                          tracking_mode_locked, source_version, source_occurred_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (product_id) DO UPDATE SET
                            seller_id = EXCLUDED.seller_id, sku = EXCLUDED.sku, name = EXCLUDED.name,
                            tracking_mode = EXCLUDED.tracking_mode, active = EXCLUDED.active,
                            tracking_mode_locked = EXCLUDED.tracking_mode_locked,
                            source_version = EXCLUDED.source_version,
                            source_occurred_at = EXCLUDED.source_occurred_at, updated_at = now()
                        WHERE t.source_version < EXCLUDED.source_version
                        """)
                .params(p.productId(), p.sellerId(), p.sku(), p.name(), p.trackingMode().name(), p.active(),
                        p.trackingModeLocked(), p.version(), p.sourceOccurredAt().atOffset(ZoneOffset.UTC))
                .update() == 1;
    }

    boolean isEmpty() {
        return jdbc.sql("SELECT NOT EXISTS (SELECT 1 FROM product_summary)").query(Boolean.class).single();
    }
}
