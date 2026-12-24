package com.wfp.inventory.reservation;

import com.wfp.inventory.common.inbox.NonRetryableEventException;
import com.wfp.inventory.common.util.Ids;
import com.wfp.inventory.reservation.ReservationRepository.AllocatedItem;
import com.wfp.inventory.reservation.ReservationRepository.Reservation;
import com.wfp.inventory.unit.UnitHistoryCause;
import com.wfp.inventory.unit.UnitStatus;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The writes of picking, packing and shipping. The caller holds the locks. A guarded update that changes nothing cannot
 * happen under them; it aborts the transaction and dead-letters the event.
 */
@Repository
@RequiredArgsConstructor
class ConsumptionRepository {

    record OutboundUnit(UUID id, UUID warehouseId) {
    }

    private final JdbcClient jdbc;

    /** Lowers {@code on_hand} and {@code reserved} of the item and writes the ledger entry. */
    void pickStockItem(Reservation reservation, UUID orderId, AllocatedItem item, Instant at) {
        guarded(jdbc.sql("""
                        UPDATE stock_item SET on_hand = on_hand - :q, reserved = reserved - :q,
                            last_movement_at = now(), updated_at = now(), updated_by = NULL, version = version + 1
                        WHERE id = :id AND on_hand >= :q AND reserved >= :q""")
                .param("q", item.quantity()).param("id", item.stockItemId()).update(),
                "stock item " + item.stockItemId());
        jdbc.sql("""
                        INSERT INTO stock_movement (id, seller_id, product_id, warehouse_id, location_id,
                                                    stock_item_id, movement_type, on_hand_delta, reserved_delta,
                                                    source_type, source_id, occurred_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'PICK', ?, ?, 'FULFILLMENT_ORDER', ?, ?)""")
                .params(Ids.newId(), reservation.sellerId(), item.productId(), reservation.warehouseId(),
                        item.locationId(), item.stockItemId(), -item.quantity(), -item.quantity(), orderId,
                        Timestamp.from(at))
                .update();
    }

    /** {@code RESERVED -> PICKED}: the unit leaves its location and belongs to the order. */
    void pickUnit(UUID unitId, Reservation reservation, UUID orderId, Instant at) {
        guarded(jdbc.sql("""
                        UPDATE inventory_unit SET status = 'PICKED', location_id = NULL, outbound_order_id = ?,
                            updated_at = now(), updated_by = NULL, version = version + 1
                        WHERE id = ? AND status = 'RESERVED' AND current_reservation_id = ?""")
                .params(orderId, unitId, reservation.id()).update(), "unit " + unitId);
        insertHistory(unitId, reservation.sellerId(), reservation.warehouseId(), UnitStatus.RESERVED,
                UnitStatus.PICKED, UnitHistoryCause.PICKED, orderId, at);
    }

    void pickProductStock(UUID productId, int quantity) {
        guarded(jdbc.sql("""
                        UPDATE product_stock SET on_hand = on_hand - :q, reserved = reserved - :q, updated_at = now(),
                            updated_by = NULL, version = version + 1
                        WHERE product_id = :id AND on_hand >= :q AND reserved >= :q""")
                .param("q", quantity).param("id", productId).update(), "totals of product " + productId);
    }

    void markConsumed(UUID reservationId, Instant at) {
        guarded(jdbc.sql("""
                        UPDATE reservation SET status = 'CONSUMED', consumed_at = ?, updated_at = now(),
                            updated_by = NULL, version = version + 1
                        WHERE id = ? AND status = 'ACTIVE'""")
                .params(Timestamp.from(at), reservationId).update(), "reservation " + reservationId);
    }

    /** Locks, in ascending ID order, those of the units that the order picked and that are in the status. */
    List<OutboundUnit> lockUnitsOfOrder(Collection<UUID> unitIds, UUID orderId, UUID sellerId, UnitStatus status) {
        return jdbc.sql("""
                        SELECT id, warehouse_id FROM inventory_unit
                        WHERE id IN (:ids) AND outbound_order_id = :order AND seller_id = :seller AND status = :status
                        ORDER BY id FOR UPDATE""")
                .param("ids", unitIds).param("order", orderId).param("seller", sellerId)
                .param("status", status.name())
                .query((row, n) -> new OutboundUnit(row.getObject("id", UUID.class),
                        row.getObject("warehouse_id", UUID.class)))
                .list();
    }

    void moveUnit(OutboundUnit unit, UUID orderId, UUID sellerId, UnitStatus from, UnitStatus to,
                  UnitHistoryCause cause, Instant at) {
        guarded(jdbc.sql("""
                        UPDATE inventory_unit SET status = ?, updated_at = now(), updated_by = NULL,
                            version = version + 1
                        WHERE id = ? AND status = ?""")
                .params(to.name(), unit.id(), from.name()).update(), "unit " + unit.id());
        insertHistory(unit.id(), sellerId, unit.warehouseId(), from, to, cause, orderId, at);
    }

    /** A unit that was picked has no location any more. */
    private void insertHistory(UUID unitId, UUID sellerId, UUID warehouseId, UnitStatus from, UnitStatus to,
                               UnitHistoryCause cause, UUID orderId, Instant at) {
        jdbc.sql("""
                        INSERT INTO inventory_unit_history (id, unit_id, seller_id, from_status, to_status,
                                                            warehouse_id, cause, cause_id, occurred_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(Ids.newId(), unitId, sellerId, from.name(), to.name(), warehouseId, cause.name(), orderId,
                        Timestamp.from(at))
                .update();
    }

    private static void guarded(int rows, String what) {
        if (rows != 1) {
            throw new NonRetryableEventException("Nothing to consume in " + what + " under the lock");
        }
    }
}
