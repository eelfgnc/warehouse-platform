package com.wfp.inventory.move;

import com.wfp.inventory.common.util.Ids;
import java.sql.Timestamp;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The writes of a move. The caller holds the product lock. Units are written set-wise, so that a move of many units
 * stays a handful of statements.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockMoveRepository {

    private final JdbcClient jdbc;

    /** Guarded: the source never loses reserved stock, whatever the caller checked. */
    void changeCounters(NewMove move) {
        int source = changeItem(move, move.fromStockItemId(), -move.quantity());
        int target = changeItem(move, move.toStockItemId(), move.quantity());
        if (source != 1 || target != 1) {
            throw new IllegalStateException("The counters of move " + move.id() + " changed under lock");
        }
    }

    private int changeItem(NewMove move, UUID stockItemId, int delta) {
        return jdbc.sql("""
                        UPDATE stock_item SET on_hand = on_hand + :delta, last_movement_at = :at, updated_at = now(),
                            updated_by = :user, version = version + 1
                        WHERE id = :item AND on_hand + :delta >= reserved""")
                .param("delta", delta)
                .param("at", Timestamp.from(move.movedAt()))
                .param("user", move.movedBy())
                .param("item", stockItemId)
                .update();
    }

    /** The record itself and its two ledger rows, one on each side. */
    void insert(NewMove m) {
        Timestamp at = Timestamp.from(m.movedAt());
        jdbc.sql("""
                        INSERT INTO stock_move (id, seller_id, product_id, sku, tracking_mode, warehouse_id,
                                                from_location_id, to_location_id, from_stock_item_id, to_stock_item_id,
                                                quantity, note, moved_at, created_at, created_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(m.id(), m.sellerId(), m.productId(), m.sku(), m.trackingMode().name(), m.warehouseId(),
                        m.fromLocationId(), m.toLocationId(), m.fromStockItemId(), m.toStockItemId(), m.quantity(),
                        m.note(), at, at, m.movedBy())
                .update();
        insertMovement(m, "MOVE_OUT", m.fromLocationId(), m.fromStockItemId(), -m.quantity());
        insertMovement(m, "MOVE_IN", m.toLocationId(), m.toStockItemId(), m.quantity());
    }

    private void insertMovement(NewMove m, String type, UUID locationId, UUID stockItemId, int delta) {
        jdbc.sql("""
                        INSERT INTO stock_movement (id, seller_id, product_id, warehouse_id, location_id,
                                                    stock_item_id, movement_type, on_hand_delta, source_type,
                                                    source_id, occurred_at, created_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'STOCK_MOVE', ?, ?, ?)""")
                .params(Ids.newId(), m.sellerId(), m.productId(), m.warehouseId(), locationId, stockItemId, type,
                        delta, m.id(), Timestamp.from(m.movedAt()), m.movedBy())
                .update();
    }

    /**
     * Puts the {@code AVAILABLE} units at the target; their status stays. Each gets a history entry with cause
     * {@code MOVE}, which the seller's history leaves out.
     */
    void moveUnits(NewMove move) {
        String[] unitIds = move.unitIds().stream().map(UUID::toString).toArray(String[]::new);
        String[] historyIds = move.unitIds().stream().map(u -> Ids.newId().toString()).toArray(String[]::new);
        int changed = jdbc.sql("""
                        UPDATE inventory_unit SET location_id = :to, updated_at = now(), updated_by = :user,
                            version = version + 1
                        WHERE id = ANY(CAST(:units AS uuid[])) AND status = 'AVAILABLE' AND location_id = :from""")
                .param("to", move.toLocationId())
                .param("from", move.fromLocationId())
                .param("user", move.movedBy())
                .param("units", unitIds)
                .update();
        if (changed != unitIds.length) {
            throw new IllegalStateException("The units of move " + move.id() + " changed under lock");
        }
        jdbc.sql("""
                        INSERT INTO inventory_unit_history (id, unit_id, seller_id, from_status, to_status,
                                                            warehouse_id, location_id, cause, cause_id, occurred_at,
                                                            created_by)
                        SELECT h.id, h.unit_id, :seller, 'AVAILABLE', 'AVAILABLE', :warehouse, :location, 'MOVE',
                               :move, :at, :user
                        FROM unnest(CAST(:ids AS uuid[]), CAST(:units AS uuid[])) AS h (id, unit_id)""")
                .param("seller", move.sellerId())
                .param("warehouse", move.warehouseId())
                .param("location", move.toLocationId())
                .param("move", move.id())
                .param("at", Timestamp.from(move.movedAt()))
                .param("user", move.movedBy())
                .param("ids", historyIds)
                .param("units", unitIds)
                .update();
        jdbc.sql("""
                        INSERT INTO stock_move_unit (move_id, unit_id, seller_id)
                        SELECT :move, u.id, :seller FROM unnest(CAST(:units AS uuid[])) AS u (id)""")
                .param("move", move.id())
                .param("seller", move.sellerId())
                .param("units", unitIds)
                .update();
    }
}
