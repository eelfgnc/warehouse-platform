package com.wfp.inbound.readmodel;

import java.sql.Timestamp;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Writes the read models (UC-INBOUND-011). A row changes only if the snapshot is newer than the stored one, so events
 * and backfill may arrive in any order. Each method returns whether the row was written.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ReadModelStore {

    private final JdbcClient jdbc;

    boolean save(ProductSnapshot p) {
        return jdbc.sql("""
                        INSERT INTO product_summary AS t (product_id, seller_id, sku, name, tracking_mode,
                                                          tracking_mode_locked, active, source_version)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (product_id) DO UPDATE SET
                            seller_id = EXCLUDED.seller_id, sku = EXCLUDED.sku, name = EXCLUDED.name,
                            tracking_mode = EXCLUDED.tracking_mode,
                            tracking_mode_locked = EXCLUDED.tracking_mode_locked, active = EXCLUDED.active,
                            source_version = EXCLUDED.source_version, synced_at = now()
                        WHERE t.source_version < EXCLUDED.source_version
                        """)
                .params(p.productId(), p.sellerId(), p.sku(), p.name(), p.trackingMode().name(),
                        p.trackingModeLocked(), p.active(), p.version())
                .update() == 1;
    }

    /** @param occurredAt when the state was true; the newest default receives new shipments (UC-INBOUND-001 BR-4) */
    boolean save(WarehouseSnapshot w, Instant occurredAt) {
        var address = w.address();
        return jdbc.sql("""
                        INSERT INTO warehouse_summary AS t (warehouse_id, code, name, address_line1, address_line2,
                                                            address_city, address_postal_code, address_region,
                                                            address_country, time_zone, default_for_inbound, active,
                                                            source_version, source_occurred_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (warehouse_id) DO UPDATE SET
                            code = EXCLUDED.code, name = EXCLUDED.name, address_line1 = EXCLUDED.address_line1,
                            address_line2 = EXCLUDED.address_line2, address_city = EXCLUDED.address_city,
                            address_postal_code = EXCLUDED.address_postal_code,
                            address_region = EXCLUDED.address_region, address_country = EXCLUDED.address_country,
                            time_zone = EXCLUDED.time_zone, default_for_inbound = EXCLUDED.default_for_inbound,
                            active = EXCLUDED.active, source_version = EXCLUDED.source_version,
                            source_occurred_at = EXCLUDED.source_occurred_at, synced_at = now()
                        WHERE t.source_version < EXCLUDED.source_version
                        """)
                .params(w.warehouseId(), w.code(), w.name(), address.line1(), address.line2(), address.city(),
                        address.postalCode(), address.region(), address.country(), w.timeZone(),
                        w.defaultForInbound(), w.active(), w.version(), Timestamp.from(occurredAt))
                .update() == 1;
    }

    boolean save(LocationSnapshot l) {
        return jdbc.sql("""
                        INSERT INTO location_summary AS t (location_id, warehouse_id, code, type, active, source_version)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON CONFLICT (location_id) DO UPDATE SET
                            warehouse_id = EXCLUDED.warehouse_id, code = EXCLUDED.code, type = EXCLUDED.type,
                            active = EXCLUDED.active, source_version = EXCLUDED.source_version, synced_at = now()
                        WHERE t.source_version < EXCLUDED.source_version
                        """)
                .params(l.locationId(), l.warehouseId(), l.code(), l.type().name(), l.active(), l.version())
                .update() == 1;
    }

    boolean isEmpty(String table) {
        return jdbc.sql("SELECT NOT EXISTS (SELECT 1 FROM " + table + ")").query(Boolean.class).single();
    }
}
