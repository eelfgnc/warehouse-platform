package com.wfp.inventory.readmodel;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes the read models (UC-INVENTORY-019). A row changes only if the snapshot has a higher {@code version} than the
 * stored one, so events and backfill may arrive in any order. The {@code save} methods return whether the row was
 * written.
 */
@Repository
@RequiredArgsConstructor
class ReadModelStore {

    private final JdbcClient jdbc;

    boolean save(ProductSnapshot p) {
        return jdbc.sql("""
                        INSERT INTO product_summary AS t (product_id, seller_id, sku, name, tracking_mode, active,
                                                          tracking_mode_locked, source_version)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (product_id) DO UPDATE SET
                            seller_id = EXCLUDED.seller_id, sku = EXCLUDED.sku, name = EXCLUDED.name,
                            tracking_mode = EXCLUDED.tracking_mode, active = EXCLUDED.active,
                            tracking_mode_locked = EXCLUDED.tracking_mode_locked,
                            source_version = EXCLUDED.source_version, updated_at = now()
                        WHERE t.source_version < EXCLUDED.source_version
                        """)
                .params(p.productId(), p.sellerId(), p.sku(), p.name(), p.trackingMode().name(), p.active(),
                        p.trackingModeLocked(), p.version())
                .update() == 1;
    }

    /**
     * A product that is new to inventory ({@code ProductCreated}, or read by the backfill) also gets its stock totals
     * row with zeros. An existing row, with whatever stock it has, stays as it is.
     */
    @Transactional
    public boolean saveNew(ProductSnapshot p) {
        jdbc.sql("INSERT INTO product_stock (product_id, seller_id) VALUES (?, ?) ON CONFLICT (product_id) DO NOTHING")
                .params(p.productId(), p.sellerId())
                .update();
        return save(p);
    }

    boolean save(WarehouseSnapshot w) {
        return jdbc.sql("""
                        INSERT INTO warehouse_summary AS t (warehouse_id, code, name, country, active, source_version)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON CONFLICT (warehouse_id) DO UPDATE SET
                            code = EXCLUDED.code, name = EXCLUDED.name, country = EXCLUDED.country,
                            active = EXCLUDED.active, source_version = EXCLUDED.source_version, updated_at = now()
                        WHERE t.source_version < EXCLUDED.source_version
                        """)
                .params(w.warehouseId(), w.code(), w.name(), w.address().country(), w.active(), w.version())
                .update() == 1;
    }

    boolean save(LocationSnapshot l) {
        return jdbc.sql("""
                        INSERT INTO location_summary AS t (location_id, warehouse_id, code, type, active, source_version)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON CONFLICT (location_id) DO UPDATE SET
                            warehouse_id = EXCLUDED.warehouse_id, code = EXCLUDED.code, type = EXCLUDED.type,
                            active = EXCLUDED.active, source_version = EXCLUDED.source_version, updated_at = now()
                        WHERE t.source_version < EXCLUDED.source_version
                        """)
                .params(l.locationId(), l.warehouseId(), l.code(), l.type().name(), l.active(), l.version())
                .update() == 1;
    }

    /** @param table one of the constant table names of {@link ReadModelBackfill} */
    boolean isEmpty(String table) {
        return jdbc.sql("SELECT NOT EXISTS (SELECT 1 FROM " + table + ")").query(Boolean.class).single();
    }
}
