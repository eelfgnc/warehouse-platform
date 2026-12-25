package com.wfp.inventory.adjustment;

import com.wfp.inventory.common.util.Ids;
import com.wfp.inventory.readmodel.LocationType;
import com.wfp.inventory.readmodel.TrackingMode;
import com.wfp.inventory.unit.UnitStatus;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The writes of an adjustment. The caller holds the product lock. Units are written set-wise, so that one adjustment of
 * many units stays a handful of statements; lists of them go to the database as arrays, which have no parameter limit.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockAdjustmentRepository {

    record Product(UUID sellerId, String sku, TrackingMode trackingMode) {
    }

    record Location(UUID warehouseId, LocationType type, boolean active) {
    }

    record Item(UUID id, int onHand, int reserved) {
    }

    record Unit(UUID id, String barcode, String manufacturerSerial, UnitStatus status, UUID warehouseId,
                UUID locationId) {
    }

    private final JdbcClient jdbc;

    Optional<Product> product(UUID productId) {
        return jdbc.sql("SELECT seller_id, sku, tracking_mode FROM product_summary WHERE product_id = ?")
                .param(productId)
                .query((rs, row) -> new Product(rs.getObject("seller_id", UUID.class), rs.getString("sku"),
                        TrackingMode.valueOf(rs.getString("tracking_mode"))))
                .optional();
    }

    Optional<Location> location(UUID locationId) {
        return jdbc.sql("SELECT warehouse_id, type, active FROM location_summary WHERE location_id = ?")
                .param(locationId)
                .query((rs, row) -> new Location(rs.getObject("warehouse_id", UUID.class),
                        LocationType.valueOf(rs.getString("type")), rs.getBoolean("active")))
                .optional();
    }

    Optional<Item> lockItem(UUID locationId, UUID productId) {
        return jdbc.sql("""
                        SELECT id, on_hand, reserved FROM stock_item WHERE location_id = ? AND product_id = ?
                        FOR UPDATE""")
                .params(locationId, productId)
                .query((rs, row) -> new Item(rs.getObject("id", UUID.class), rs.getInt("on_hand"),
                        rs.getInt("reserved")))
                .optional();
    }

    /** A new stock item with zero counters. Every creator holds the product lock, so there is no race. */
    Item createItem(UUID sellerId, UUID productId, TrackingMode mode, UUID warehouseId, UUID locationId, UUID user) {
        UUID id = Ids.newId();
        jdbc.sql("""
                        INSERT INTO stock_item (id, seller_id, product_id, tracking_mode, warehouse_id, location_id,
                                                created_by, updated_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, sellerId, productId, mode.name(), warehouseId, locationId, user, user)
                .update();
        return new Item(id, 0, 0);
    }

    /** The units of the product with these barcodes, locked in ascending ID order. */
    List<Unit> lockUnits(UUID productId, List<String> barcodes) {
        return jdbc.sql("""
                        SELECT id, barcode, manufacturer_serial, status, warehouse_id, location_id FROM inventory_unit
                        WHERE product_id = :product AND barcode = ANY(:barcodes) ORDER BY id FOR UPDATE""")
                .param("product", productId)
                .param("barcodes", barcodes.toArray(String[]::new))
                .query((rs, row) -> new Unit(rs.getObject("id", UUID.class), rs.getString("barcode"),
                        rs.getString("manufacturer_serial"), UnitStatus.valueOf(rs.getString("status")),
                        rs.getObject("warehouse_id", UUID.class), rs.getObject("location_id", UUID.class)))
                .list();
    }

    /** Guarded: the stock item never loses reserved stock, whatever the caller checked. */
    void changeCounters(NewAdjustment adjustment) {
        int items = jdbc.sql("""
                        UPDATE stock_item SET on_hand = on_hand + :delta, last_movement_at = :at, updated_at = now(),
                            updated_by = :user, version = version + 1
                        WHERE id = :item AND on_hand + :delta >= reserved""")
                .param("delta", adjustment.quantityDelta())
                .param("at", Timestamp.from(adjustment.adjustedAt()))
                .param("user", adjustment.adjustedBy())
                .param("item", adjustment.stockItemId())
                .update();
        int totals = jdbc.sql("""
                        UPDATE product_stock SET on_hand = on_hand + :delta, updated_at = now(), updated_by = :user,
                            version = version + 1
                        WHERE product_id = :product""")
                .param("delta", adjustment.quantityDelta())
                .param("user", adjustment.adjustedBy())
                .param("product", adjustment.productId())
                .update();
        if (items != 1 || totals != 1) {
            throw new IllegalStateException("The counters of adjustment " + adjustment.id() + " changed under lock");
        }
    }

    /**
     * Moves the units between {@code AVAILABLE} and {@code LOST}, or from {@code AVAILABLE} into the quarantine lot of
     * a damage, with their history. The lot must exist.
     */
    void changeUnits(NewAdjustment adjustment, UnitStatus from, UnitStatus to) {
        String[] unitIds = adjustment.units().stream().map(u -> u.id().toString()).toArray(String[]::new);
        String[] historyIds = adjustment.units().stream().map(u -> Ids.newId().toString()).toArray(String[]::new);
        var damage = adjustment.damage();
        // a lost unit has no location (state machine 5.2); a damaged one is in quarantine (TL-35)
        UUID location = damage != null ? damage.quarantineLocationId()
                : to == UnitStatus.LOST ? null : adjustment.locationId();
        int changed = jdbc.sql("""
                        UPDATE inventory_unit SET status = :to, location_id = :location, current_reservation_id = NULL,
                            quarantine_lot_id = :lot, quarantine_reason_code = :reason, updated_at = now(), updated_by = :user, version = version + 1
                        WHERE id = ANY(CAST(:units AS uuid[])) AND status = :from""")
                .param("to", to.name())
                .param("location", location, Types.OTHER)
                .param("lot", damage == null ? null : damage.quarantineLotId(), Types.OTHER)
                .param("reason", damage == null ? null : damage.reason().name(), Types.VARCHAR)
                .param("user", adjustment.adjustedBy())
                .param("units", unitIds)
                .param("from", from.name())
                .update();
        if (changed != unitIds.length) {
            throw new IllegalStateException("The units of adjustment " + adjustment.id() + " changed under lock");
        }
        jdbc.sql("""
                        INSERT INTO inventory_unit_history (id, unit_id, seller_id, from_status, to_status,
                                                            warehouse_id, location_id, cause, cause_id, occurred_at,
                                                            created_by)
                        SELECT h.id, h.unit_id, :seller, :from, :to, :warehouse, CAST(:location AS uuid),
                               'ADJUSTMENT', :adjustment, :at, :user
                        FROM unnest(CAST(:ids AS uuid[]), CAST(:units AS uuid[])) AS h (id, unit_id)""")
                .param("seller", adjustment.sellerId())
                .param("from", from.name())
                .param("to", to.name())
                .param("warehouse", adjustment.warehouseId())
                .param("location", location, Types.OTHER)
                .param("adjustment", adjustment.id())
                .param("at", Timestamp.from(adjustment.adjustedAt()))
                .param("user", adjustment.adjustedBy())
                .param("ids", historyIds)
                .param("units", unitIds)
                .update();
        jdbc.sql("""
                        INSERT INTO stock_adjustment_unit (adjustment_id, unit_id, seller_id, from_status, to_status,
                                                           created_by)
                        SELECT :adjustment, u.id, :seller, :from, :to, :user
                        FROM unnest(CAST(:units AS uuid[])) AS u (id)""")
                .param("adjustment", adjustment.id())
                .param("seller", adjustment.sellerId())
                .param("from", from.name())
                .param("to", to.name())
                .param("user", adjustment.adjustedBy())
                .param("units", unitIds)
                .update();
    }

    /** The record itself and its ledger row. */
    void insert(NewAdjustment a) {
        Timestamp at = Timestamp.from(a.adjustedAt());
        var damage = a.damage();
        jdbc.sql("""
                        INSERT INTO stock_adjustment (id, seller_id, product_id, sku, tracking_mode, warehouse_id,
                                                      location_id, stock_item_id, quantity_delta, reason_code, note,
                                                      seller_note, damage_reason_code, quarantine_lot_id,
                                                      quarantine_location_id, adjusted_at, created_at, created_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(a.id(), a.sellerId(), a.productId(), a.sku(), a.trackingMode().name(), a.warehouseId(),
                        a.locationId(), a.stockItemId(), a.quantityDelta(), a.reason().name(), a.note(),
                        a.sellerNote(), damage == null ? null : damage.reason().name(),
                        damage == null ? null : damage.quarantineLotId(),
                        damage == null ? null : damage.quarantineLocationId(), at, at, a.adjustedBy())
                .update();
        jdbc.sql("""
                        INSERT INTO stock_movement (id, seller_id, product_id, warehouse_id, location_id,
                                                    stock_item_id, movement_type, on_hand_delta, source_type,
                                                    source_id, occurred_at, created_by)
                        VALUES (?, ?, ?, ?, ?, ?, 'ADJUSTMENT', ?, 'STOCK_ADJUSTMENT', ?, ?, ?)""")
                .params(Ids.newId(), a.sellerId(), a.productId(), a.warehouseId(), a.locationId(), a.stockItemId(),
                        a.quantityDelta(), a.id(), at, a.adjustedBy())
                .update();
    }
}
