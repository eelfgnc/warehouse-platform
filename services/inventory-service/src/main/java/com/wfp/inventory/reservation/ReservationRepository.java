package com.wfp.inventory.reservation;

import com.wfp.inventory.common.inbox.NonRetryableEventException;
import com.wfp.inventory.common.util.Ids;
import com.wfp.inventory.reservation.LocationPlan.Bin;
import com.wfp.inventory.reservation.ReservationEvents.FailureReason;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The reservation tables and the counter changes of a reservation and its release. The caller holds the product locks
 * (data model 3.3). A guarded update that changes nothing cannot happen under those locks; it aborts the transaction and
 * dead-letters the event (UC-INVENTORY-014 E3).
 */
@Repository
@RequiredArgsConstructor
class ReservationRepository {

    record Product(UUID id, UUID sellerId, boolean active) {
    }

    record Warehouse(UUID id, String code, String country) {
    }

    record ProductBin(UUID productId, Bin bin) {
    }

    enum ReservationStatus {
        ACTIVE,
        CONSUMED,
        RELEASED
    }

    /** The parts of a reservation that never change. */
    record Reservation(UUID id, UUID sellerId, UUID warehouseId) {
    }

    record AllocatedItem(UUID allocationId, UUID productId, UUID stockItemId, UUID locationId, int quantity,
                         boolean serialized) {
    }

    record AllocatedUnit(UUID allocationId, UUID unitId) {
    }

    /** First key of the order locks. The two-key advisory locks never meet the one-key lock of the outbox relay. */
    private static final int ORDER_LOCKS = 1;

    private final JdbcClient jdbc;

    /**
     * Holds the order until the transaction ends. The reservation and the cancellation take this lock before any
     * other, because an order without a reservation has no row to lock. Two orders with the same hash only wait for
     * each other.
     */
    void lockOrder(UUID orderId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(?, hashtext(?))")
                .params(ORDER_LOCKS, orderId.toString())
                .query((row, n) -> orderId)
                .single();
    }

    boolean cancelled(UUID orderId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM order_cancellation WHERE fulfillment_order_id = ?)")
                .param(orderId).query(Boolean.class).single();
    }

    /** Remembers the cancellation of an order without a reservation. A second cancellation changes nothing. */
    void insertCancellation(UUID orderId, UUID sellerId) {
        jdbc.sql("""
                        INSERT INTO order_cancellation (fulfillment_order_id, seller_id) VALUES (?, ?)
                        ON CONFLICT (fulfillment_order_id) DO NOTHING""")
                .params(orderId, sellerId)
                .update();
    }

    List<Product> products(Collection<UUID> productIds) {
        return jdbc.sql("SELECT product_id, seller_id, active FROM product_summary WHERE product_id IN (:ids)")
                .param("ids", productIds)
                .query((row, n) -> new Product(row.getObject("product_id", UUID.class),
                        row.getObject("seller_id", UUID.class), row.getBoolean("active")))
                .list();
    }

    /** True if the order is reserved already, or if this attempt was made already (BR-6). */
    boolean alreadyHandled(UUID orderId, int attemptNo) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM reservation WHERE fulfillment_order_id = :order)
                            OR EXISTS (SELECT 1 FROM reservation_attempt
                                       WHERE fulfillment_order_id = :order AND attempt_no = :attempt)""")
                .param("order", orderId).param("attempt", attemptNo)
                .query(Boolean.class).single();
    }

    List<Warehouse> warehouses(Collection<UUID> warehouseIds) {
        return jdbc.sql("SELECT warehouse_id, code, country FROM warehouse_summary WHERE warehouse_id IN (:ids)")
                .param("ids", warehouseIds)
                .query((row, n) -> new Warehouse(row.getObject("warehouse_id", UUID.class), row.getString("code"),
                        row.getString("country")))
                .list();
    }

    /** Locks, in ascending ID order, the items of the products in the active {@code STORAGE} locations there. */
    List<ProductBin> lockStockItems(UUID sellerId, UUID warehouseId, Collection<UUID> productIds) {
        return jdbc.sql("""
                        SELECT s.id, s.product_id, s.location_id, l.code, s.tracking_mode, s.available
                        FROM stock_item s
                        JOIN location_summary l ON l.location_id = s.location_id AND l.warehouse_id = s.warehouse_id
                        WHERE s.seller_id = :seller AND s.warehouse_id = :warehouse AND s.product_id IN (:ids)
                          AND l.active AND l.type = 'STORAGE' AND s.available > 0
                        ORDER BY s.id
                        FOR UPDATE OF s""")
                .param("seller", sellerId).param("warehouse", warehouseId).param("ids", productIds)
                .query((row, n) -> new ProductBin(row.getObject("product_id", UUID.class),
                        new Bin(row.getObject("id", UUID.class), row.getObject("location_id", UUID.class),
                                row.getString("code"), "SERIALIZED".equals(row.getString("tracking_mode")),
                                row.getInt("available"))))
                .list();
    }

    /** Locks up to {@code quantity} available units of the product at the location, lowest ID first. */
    List<ReservationEvents.Unit> lockAvailableUnits(UUID locationId, UUID productId, int quantity) {
        return jdbc.sql("""
                        SELECT id, barcode, manufacturer_serial FROM inventory_unit
                        WHERE location_id = ? AND product_id = ? AND status = 'AVAILABLE'
                        ORDER BY id LIMIT ? FOR UPDATE""")
                .params(locationId, productId, quantity)
                .query((row, n) -> new ReservationEvents.Unit(row.getObject("id", UUID.class),
                        row.getString("barcode"), row.getString("manufacturer_serial")))
                .list();
    }

    void insertReservation(UUID id, OrderToReserve order, UUID warehouseId, Instant at) {
        jdbc.sql("""
                        INSERT INTO reservation (id, fulfillment_order_id, seller_id, warehouse_id, recipient_country,
                                                 reserved_at)
                        VALUES (?, ?, ?, ?, ?, ?)""")
                .params(id, order.orderId(), order.sellerId(), warehouseId, order.recipientCountry(),
                        Timestamp.from(at))
                .update();
        for (var line : order.lines()) {
            jdbc.sql("""
                            INSERT INTO reservation_line (id, reservation_id, seller_id, order_line_id, product_id, sku,
                                                          quantity)
                            VALUES (?, ?, ?, ?, ?, ?, ?)""")
                    .params(Ids.newId(), id, order.sellerId(), line.lineId(), line.productId(), line.sku(),
                            line.quantity())
                    .update();
        }
    }

    /** Raises {@code reserved} of the item, records the allocation and writes the ledger entry. */
    UUID allocate(UUID reservationId, UUID sellerId, UUID warehouseId, UUID productId, Bin bin, int quantity,
                  Instant at) {
        guarded(jdbc.sql("""
                        UPDATE stock_item SET reserved = reserved + :q, last_movement_at = now(), updated_at = now(),
                            updated_by = NULL, version = version + 1
                        WHERE id = :id AND on_hand - reserved >= :q""")
                .param("q", quantity).param("id", bin.stockItemId()).update(), "stock item " + bin.stockItemId());
        UUID allocationId = Ids.newId();
        jdbc.sql("""
                        INSERT INTO reservation_allocation (id, reservation_id, seller_id, product_id, stock_item_id,
                                                            location_id, location_code, quantity)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(allocationId, reservationId, sellerId, productId, bin.stockItemId(), bin.locationId(),
                        bin.locationCode(), quantity)
                .update();
        jdbc.sql("""
                        INSERT INTO stock_movement (id, seller_id, product_id, warehouse_id, location_id,
                                                    stock_item_id, movement_type, reserved_delta, source_type,
                                                    source_id, occurred_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'RESERVE', ?, 'RESERVATION', ?, ?)""")
                .params(Ids.newId(), sellerId, productId, warehouseId, bin.locationId(), bin.stockItemId(), quantity,
                        reservationId, Timestamp.from(at))
                .update();
        return allocationId;
    }

    /** Sets a locked unit to {@code RESERVED}, ties it to the allocation and writes its history entry. */
    void reserveUnit(UUID unitId, UUID allocationId, UUID reservationId, UUID sellerId, UUID warehouseId,
                     UUID locationId, Instant at) {
        guarded(jdbc.sql("""
                        UPDATE inventory_unit SET status = 'RESERVED', current_reservation_id = ?, updated_at = now(),
                            updated_by = NULL, version = version + 1
                        WHERE id = ? AND status = 'AVAILABLE'""")
                .params(reservationId, unitId).update(), "unit " + unitId);
        jdbc.sql("INSERT INTO reservation_allocation_unit (allocation_id, unit_id, seller_id) VALUES (?, ?, ?)")
                .params(allocationId, unitId, sellerId)
                .update();
        jdbc.sql("""
                        INSERT INTO inventory_unit_history (id, unit_id, seller_id, from_status, to_status,
                                                            warehouse_id, location_id, cause, cause_id, occurred_at)
                        VALUES (?, ?, ?, 'AVAILABLE', 'RESERVED', ?, ?, 'RESERVED', ?, ?)""")
                .params(Ids.newId(), unitId, sellerId, warehouseId, locationId, reservationId, Timestamp.from(at))
                .update();
    }

    void reserveProductStock(UUID productId, int quantity) {
        guarded(jdbc.sql("""
                        UPDATE product_stock SET reserved = reserved + :q, updated_at = now(), updated_by = NULL,
                            version = version + 1
                        WHERE product_id = :id AND on_hand - reserved >= :q""")
                .param("q", quantity).param("id", productId).update(), "totals of product " + productId);
    }

    void insertSucceededAttempt(OrderToReserve order, int attemptNo, UUID eventId, UUID reservationId, Instant at) {
        insertAttempt(order, attemptNo, eventId, "SUCCEEDED", null, null, reservationId, at);
    }

    void insertFailedAttempt(OrderToReserve order, int attemptNo, UUID eventId, FailureReason reason,
                             String shortagesJson, Instant at) {
        insertAttempt(order, attemptNo, eventId, "FAILED", reason.name(), shortagesJson, null, at);
    }

    private void insertAttempt(OrderToReserve order, int attemptNo, UUID eventId, String outcome, String reason,
                               String shortagesJson, UUID reservationId, Instant at) {
        jdbc.sql("""
                        INSERT INTO reservation_attempt (id, fulfillment_order_id, seller_id, attempt_no,
                                                         trigger_event_id, outcome, failure_reason, shortages,
                                                         reservation_id, attempted_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)""")
                .params(Ids.newId(), order.orderId(), order.sellerId(), attemptNo, eventId, outcome, reason,
                        shortagesJson, reservationId, Timestamp.from(at))
                .update();
    }

    Optional<Reservation> reservationOfOrder(UUID orderId) {
        return jdbc.sql("SELECT id, seller_id, warehouse_id FROM reservation WHERE fulfillment_order_id = ?")
                .param(orderId)
                .query((row, n) -> new Reservation(row.getObject("id", UUID.class),
                        row.getObject("seller_id", UUID.class), row.getObject("warehouse_id", UUID.class)))
                .optional();
    }

    List<UUID> allocatedProducts(UUID reservationId) {
        return jdbc.sql("SELECT DISTINCT product_id FROM reservation_allocation WHERE reservation_id = ?")
                .param(reservationId).query(UUID.class).list();
    }

    ReservationStatus status(UUID reservationId) {
        return ReservationStatus.valueOf(jdbc.sql("SELECT status FROM reservation WHERE id = ?")
                .param(reservationId).query(String.class).single());
    }

    /**
     * The allocations with their stock items locked in ascending ID order. The location is not filtered: stock of a
     * deactivated location is given back too (UC-INVENTORY-015 A2).
     */
    List<AllocatedItem> lockAllocatedItems(UUID reservationId) {
        return jdbc.sql("""
                        SELECT a.id, a.product_id, a.stock_item_id, a.location_id, a.quantity, s.tracking_mode
                        FROM reservation_allocation a
                        JOIN stock_item s ON s.id = a.stock_item_id
                        WHERE a.reservation_id = ?
                        ORDER BY s.id
                        FOR UPDATE OF s""")
                .param(reservationId)
                .query((row, n) -> new AllocatedItem(row.getObject("id", UUID.class),
                        row.getObject("product_id", UUID.class), row.getObject("stock_item_id", UUID.class),
                        row.getObject("location_id", UUID.class), row.getInt("quantity"),
                        "SERIALIZED".equals(row.getString("tracking_mode"))))
                .list();
    }

    /** The allocated units, locked in ascending ID order. */
    List<AllocatedUnit> lockAllocatedUnits(UUID reservationId) {
        return jdbc.sql("""
                        SELECT u.allocation_id, i.id
                        FROM reservation_allocation a
                        JOIN reservation_allocation_unit u ON u.allocation_id = a.id
                        JOIN inventory_unit i ON i.id = u.unit_id
                        WHERE a.reservation_id = ?
                        ORDER BY i.id
                        FOR UPDATE OF i""")
                .param(reservationId)
                .query((row, n) -> new AllocatedUnit(row.getObject("allocation_id", UUID.class),
                        row.getObject("id", UUID.class)))
                .list();
    }

    /** Lowers {@code reserved} of the item and writes the ledger entry. */
    void releaseStockItem(Reservation reservation, AllocatedItem item, Instant at) {
        released(jdbc.sql("""
                        UPDATE stock_item SET reserved = reserved - :q, last_movement_at = now(), updated_at = now(),
                            updated_by = NULL, version = version + 1
                        WHERE id = :id AND reserved >= :q""")
                .param("q", item.quantity()).param("id", item.stockItemId()).update(),
                "stock item " + item.stockItemId());
        jdbc.sql("""
                        INSERT INTO stock_movement (id, seller_id, product_id, warehouse_id, location_id,
                                                    stock_item_id, movement_type, reserved_delta, source_type,
                                                    source_id, occurred_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'RELEASE', ?, 'RESERVATION', ?, ?)""")
                .params(Ids.newId(), reservation.sellerId(), item.productId(), reservation.warehouseId(),
                        item.locationId(), item.stockItemId(), -item.quantity(), reservation.id(), Timestamp.from(at))
                .update();
    }

    /** Sets a locked unit back to {@code AVAILABLE} and writes its history entry. */
    void releaseUnit(UUID unitId, Reservation reservation, UUID locationId, Instant at) {
        released(jdbc.sql("""
                        UPDATE inventory_unit SET status = 'AVAILABLE', current_reservation_id = NULL,
                            updated_at = now(), updated_by = NULL, version = version + 1
                        WHERE id = ? AND status = 'RESERVED' AND current_reservation_id = ?""")
                .params(unitId, reservation.id()).update(), "unit " + unitId);
        jdbc.sql("""
                        INSERT INTO inventory_unit_history (id, unit_id, seller_id, from_status, to_status,
                                                            warehouse_id, location_id, cause, cause_id, occurred_at)
                        VALUES (?, ?, ?, 'RESERVED', 'AVAILABLE', ?, ?, 'RELEASED', ?, ?)""")
                .params(Ids.newId(), unitId, reservation.sellerId(), reservation.warehouseId(), locationId,
                        reservation.id(), Timestamp.from(at))
                .update();
    }

    void releaseProductStock(UUID productId, int quantity) {
        released(jdbc.sql("""
                        UPDATE product_stock SET reserved = reserved - :q, updated_at = now(), updated_by = NULL,
                            version = version + 1
                        WHERE product_id = :id AND reserved >= :q""")
                .param("q", quantity).param("id", productId).update(), "totals of product " + productId);
    }

    void markReleased(UUID reservationId, Instant at) {
        released(jdbc.sql("""
                        UPDATE reservation SET status = 'RELEASED', released_at = ?, release_reason = 'ORDER_CANCELLED',
                            updated_at = now(), updated_by = NULL, version = version + 1
                        WHERE id = ? AND status = 'ACTIVE'""")
                .params(Timestamp.from(at), reservationId).update(), "reservation " + reservationId);
    }

    private static void guarded(int rows, String what) {
        if (rows != 1) {
            throw new NonRetryableEventException("Not enough available stock in " + what + " under the product lock");
        }
    }

    private static void released(int rows, String what) {
        if (rows != 1) {
            throw new NonRetryableEventException("Nothing to release in " + what + " under the product lock");
        }
    }
}
