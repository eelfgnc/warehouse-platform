package com.wfp.inventory.reservation;

import com.wfp.inventory.common.inbox.NonRetryableEventException;
import com.wfp.inventory.common.util.Ids;
import com.wfp.inventory.reservation.LocationPlan.Bin;
import com.wfp.inventory.reservation.ReservationEvents.FailureReason;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The reservation tables and the counter changes of a reservation. The caller holds the product locks (data model 3.3).
 * A guarded update that changes nothing cannot happen under those locks; it aborts the transaction and dead-letters the
 * event (UC-INVENTORY-014 E3).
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

    private final JdbcClient jdbc;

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

    private static void guarded(int rows, String what) {
        if (rows != 1) {
            throw new NonRetryableEventException("Not enough available stock in " + what + " under the product lock");
        }
    }
}
