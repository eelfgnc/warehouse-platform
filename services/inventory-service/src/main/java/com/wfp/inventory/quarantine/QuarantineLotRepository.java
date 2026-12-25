package com.wfp.inventory.quarantine;

import com.wfp.inventory.common.util.Ids;
import com.wfp.inventory.readmodel.TrackingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Writes of lots. For a new lot the caller holds the product lock; {@code created_by} and {@code updated_by} stay
 * {@code NULL} for a lot from an inspection (a system action) and name the manager for a damaged one. A decision locks the lot row only; a disposal holds the product lock and then locks the
 * lot row, and names the staff user in what it writes.
 */
@Repository
@RequiredArgsConstructor
class QuarantineLotRepository {

    record Location(UUID id, UUID warehouseId, String code) {
    }

    /** A lot: what a decision or disposal checks and what their events carry (common lot fields of events.md). */
    record Lot(UUID id, String lotNumber, UUID sellerId, UUID warehouseId, UUID locationId, UUID productId,
               String sku, TrackingMode trackingMode, int quantity, LotSource sourceType, UUID sourceShipmentId,
               String sourceShipmentNumber, UUID sourceAdjustmentId, LotStatus status, long version) {
    }

    record Unit(UUID unitId, String barcode, String manufacturerSerial, String reasonCode) {
    }

    private final JdbcClient jdbc;

    Optional<Location> location(UUID locationId) {
        return jdbc.sql("SELECT warehouse_id, code FROM location_summary WHERE location_id = ?")
                .param(locationId)
                .query((rs, row) -> new Location(locationId, rs.getObject("warehouse_id", UUID.class),
                        rs.getString("code")))
                .optional();
    }

    /** Whether inventory knows one of these products as another seller's. Unknown products are nobody's. */
    boolean belongsToAnotherSeller(List<UUID> productIds, UUID sellerId) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM product_stock WHERE product_id IN (:ids) AND seller_id <> :seller)
                            OR EXISTS (SELECT 1 FROM product_summary
                                       WHERE product_id IN (:ids) AND seller_id <> :seller)""")
                .param("ids", productIds)
                .param("seller", sellerId)
                .query(Boolean.class)
                .single();
    }

    boolean existsForLine(UUID lineId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM quarantine_lot WHERE source_shipment_line_id = ?)")
                .param(lineId).query(Boolean.class).single();
    }

    /** From a sequence, so unique under concurrency. */
    String nextLotNumber() {
        long number = jdbc.sql("SELECT nextval('quarantine_lot_number_seq')").query(Long.class).single();
        return "QL-%08d".formatted(number);
    }

    void insert(NewLot lot) {
        var source = lot.source();
        jdbc.sql("""
                        INSERT INTO quarantine_lot (id, lot_number, seller_id, product_id, sku, tracking_mode,
                                                    warehouse_id, location_id, quantity, source_type,
                                                    source_shipment_id, source_shipment_number,
                                                    source_shipment_line_id, source_adjustment_id, created_at,
                                                    updated_at, created_by, updated_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(lot.id(), lot.lotNumber(), lot.sellerId(), lot.productId(), lot.sku(),
                        lot.trackingMode().name(), lot.warehouseId(), lot.location().id(), lot.quantity(),
                        source.type().name(), source.shipmentId(), source.shipmentNumber(), source.shipmentLineId(),
                        source.adjustmentId(), Timestamp.from(lot.createdAt()), Timestamp.from(lot.createdAt()),
                        lot.createdBy(), lot.createdBy())
                .update();
    }

    void insertReasons(NewLot lot) {
        for (var reason : lot.reasons()) {
            jdbc.sql("""
                            INSERT INTO quarantine_lot_reason (id, lot_id, seller_id, reason_code, quantity, note,
                                                               created_by)
                            VALUES (?, ?, ?, ?, ?, ?, ?)""")
                    .params(Ids.newId(), lot.id(), lot.sellerId(), reason.reasonCode().name(), reason.quantity(),
                            reason.note(), lot.createdBy())
                    .update();
        }
    }

    void insertAttachments(NewLot lot) {
        var ids = lot.attachmentIds();
        for (int position = 0; position < ids.size(); position++) {
            jdbc.sql("""
                            INSERT INTO quarantine_lot_attachment (lot_id, attachment_id, seller_id, position,
                                                                   created_by)
                            VALUES (?, ?, ?, ?, ?)""")
                    .params(lot.id(), ids.get(position), lot.sellerId(), position, lot.createdBy())
                    .update();
        }
    }

    /**
     * Inserts a {@code QUARANTINED} unit of an inspection with its first history entry.
     *
     * @return false if a unit with this ID or barcode exists already (nothing inserted)
     */
    boolean insertUnit(NewLot lot, InspectionCompleted.Unit unit, Instant inspectedAt) {
        UUID shipmentId = lot.source().shipmentId();
        int inserted = jdbc.sql("""
                        INSERT INTO inventory_unit (id, barcode, manufacturer_serial, seller_id, product_id,
                                                    warehouse_id, location_id, status, quarantine_lot_id,
                                                    quarantine_reason_code, source_shipment_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 'QUARANTINED', ?, ?, ?)
                        ON CONFLICT DO NOTHING""")
                .params(unit.unitId(), unit.barcode(), unit.manufacturerSerial(), lot.sellerId(), lot.productId(),
                        lot.warehouseId(), lot.location().id(), lot.id(),
                        unit.reasonCode() == null ? null : unit.reasonCode().name(), shipmentId)
                .update();
        if (inserted == 0) {
            return false;
        }
        jdbc.sql("""
                        INSERT INTO inventory_unit_history (id, unit_id, seller_id, to_status, warehouse_id,
                                                            location_id, cause, cause_id, occurred_at)
                        VALUES (?, ?, ?, 'QUARANTINED', ?, ?, 'INSPECTION_REJECTED', ?, ?)""")
                .params(Ids.newId(), unit.unitId(), lot.sellerId(), lot.warehouseId(), lot.location().id(),
                        shipmentId, Timestamp.from(inspectedAt))
                .update();
        return true;
    }

    void addToQuarantined(NewLot lot) {
        jdbc.sql("""
                        UPDATE product_stock SET quarantined = quarantined + ?, updated_at = now(), updated_by = ?,
                            version = version + 1
                        WHERE product_id = ?""")
                .params(lot.quantity(), lot.createdBy(), lot.productId())
                .update();
    }

    /** The ledger row of the lot's arrival; its source is the inspected shipment or the adjustment. */
    void insertMovement(NewLot lot, Instant occurredAt) {
        boolean inspected = lot.source().type() == LotSource.INSPECTION;
        jdbc.sql("""
                        INSERT INTO stock_movement (id, seller_id, product_id, warehouse_id, location_id,
                                                    quarantine_lot_id, movement_type, quarantined_delta, source_type,
                                                    source_id, occurred_at, created_by)
                        VALUES (?, ?, ?, ?, ?, ?, 'QUARANTINE_IN', ?, ?, ?, ?, ?)""")
                .params(Ids.newId(), lot.sellerId(), lot.productId(), lot.warehouseId(), lot.location().id(),
                        lot.id(), lot.quantity(), inspected ? "INBOUND_SHIPMENT" : "STOCK_ADJUSTMENT",
                        inspected ? lot.source().shipmentId() : lot.source().adjustmentId(),
                        Timestamp.from(occurredAt), lot.createdBy())
                .update();
    }

    private static final String LOT = """
            SELECT id, lot_number, seller_id, warehouse_id, location_id, product_id, sku, tracking_mode, quantity,
                   source_type, source_shipment_id, source_shipment_number, source_adjustment_id, status, version
            FROM quarantine_lot WHERE id = ?""";

    /** Empty for an unknown lot and for another seller's lot. */
    Optional<Lot> lockOwn(UUID sellerId, UUID lotId) {
        return jdbc.sql(LOT + " AND seller_id = ? FOR UPDATE")
                .params(lotId, sellerId)
                .query(QuarantineLotRepository::lot)
                .optional();
    }

    /** Without a lock: only for what never changes (seller, product, warehouse), before the product lock is taken. */
    Optional<Lot> find(UUID lotId) {
        return jdbc.sql(LOT).param(lotId).query(QuarantineLotRepository::lot).optional();
    }

    /** Lots are never deleted. The caller holds the product lock. */
    Lot lock(UUID lotId) {
        return jdbc.sql(LOT + " FOR UPDATE").param(lotId).query(QuarantineLotRepository::lot).single();
    }

    private static Lot lot(ResultSet rs, int row) throws SQLException {
        return new Lot(rs.getObject("id", UUID.class), rs.getString("lot_number"),
                rs.getObject("seller_id", UUID.class), rs.getObject("warehouse_id", UUID.class),
                rs.getObject("location_id", UUID.class), rs.getObject("product_id", UUID.class), rs.getString("sku"),
                TrackingMode.valueOf(rs.getString("tracking_mode")), rs.getInt("quantity"),
                LotSource.valueOf(rs.getString("source_type")), rs.getObject("source_shipment_id", UUID.class),
                rs.getString("source_shipment_number"), rs.getObject("source_adjustment_id", UUID.class),
                LotStatus.valueOf(rs.getString("status")), rs.getLong("version"));
    }

    void decide(UUID lotId, Decision decision) {
        var recipient = decision.recipient();
        var address = recipient == null ? null : recipient.address();
        jdbc.sql("""
                        UPDATE quarantine_lot SET status = ?, decision = ?, decided_at = ?, decided_by = ?,
                            return_recipient_name = ?, return_recipient_phone = ?, return_recipient_email = ?,
                            return_address_line1 = ?, return_address_line2 = ?, return_address_city = ?,
                            return_address_postal_code = ?, return_address_region = ?, return_address_country = ?,
                            updated_at = ?, updated_by = ?, version = version + 1
                        WHERE id = ?""")
                .params(decision.status().name(), decision.decision().name(), Timestamp.from(decision.decidedAt()),
                        decision.decidedBy(), recipient == null ? null : recipient.name(),
                        recipient == null ? null : recipient.phone(), recipient == null ? null : recipient.email(),
                        address == null ? null : address.line1(), address == null ? null : address.line2(),
                        address == null ? null : address.city(), address == null ? null : address.postalCode(),
                        address == null ? null : address.region(), address == null ? null : address.country(),
                        Timestamp.from(decision.decidedAt()), decision.decidedBy(), lotId)
                .update();
    }

    void dispose(UUID lotId, Disposal disposal) {
        jdbc.sql("""
                        UPDATE quarantine_lot SET status = 'DISPOSED', disposed_at = ?, disposed_by = ?,
                            disposal_note = ?, updated_at = ?, updated_by = ?, version = version + 1
                        WHERE id = ?""")
                .params(Timestamp.from(disposal.disposedAt()), disposal.disposedBy(), disposal.note(),
                        Timestamp.from(disposal.disposedAt()), disposal.disposedBy(), lotId)
                .update();
    }

    /** The units of the lot leave their location, each with a history entry. A QUANTITY lot has none. */
    void disposeUnits(Lot lot, Disposal disposal) {
        List<UUID> disposed = jdbc.sql("""
                        UPDATE inventory_unit SET status = 'DISPOSED', location_id = NULL, updated_at = ?,
                            updated_by = ?, version = version + 1
                        WHERE quarantine_lot_id = ? AND status = 'QUARANTINED'
                        RETURNING id""")
                .params(Timestamp.from(disposal.disposedAt()), disposal.disposedBy(), lot.id())
                .query(UUID.class)
                .list();
        for (UUID unitId : disposed) {
            jdbc.sql("""
                            INSERT INTO inventory_unit_history (id, unit_id, seller_id, from_status, to_status,
                                                                warehouse_id, cause, cause_id, occurred_at,
                                                                created_by)
                            VALUES (?, ?, ?, 'QUARANTINED', 'DISPOSED', ?, 'DISPOSAL', ?, ?, ?)""")
                    .params(Ids.newId(), unitId, lot.sellerId(), lot.warehouseId(), lot.id(),
                            Timestamp.from(disposal.disposedAt()), disposal.disposedBy())
                    .update();
        }
    }

    void removeFromQuarantined(Lot lot, Disposal disposal) {
        jdbc.sql("""
                        UPDATE product_stock SET quarantined = quarantined - ?, updated_at = ?, updated_by = ?,
                            version = version + 1
                        WHERE product_id = ?""")
                .params(lot.quantity(), Timestamp.from(disposal.disposedAt()), disposal.disposedBy(), lot.productId())
                .update();
    }

    void insertDisposalMovement(Lot lot, Disposal disposal) {
        jdbc.sql("""
                        INSERT INTO stock_movement (id, seller_id, product_id, warehouse_id, location_id,
                                                    quarantine_lot_id, movement_type, quarantined_delta, source_type,
                                                    source_id, occurred_at, created_by)
                        VALUES (?, ?, ?, ?, ?, ?, 'QUARANTINE_DISPOSED', ?, 'QUARANTINE_LOT', ?, ?, ?)""")
                .params(Ids.newId(), lot.sellerId(), lot.productId(), lot.warehouseId(), lot.locationId(), lot.id(),
                        -lot.quantity(), lot.id(), Timestamp.from(disposal.disposedAt()), disposal.disposedBy())
                .update();
    }

    /**
     * The goods of a lot waiting for its return leave for the order; the lot stays {@code RETURN_REQUESTED}.
     *
     * @return false if the lot is not waiting for a return or was picked already (nothing changed)
     */
    boolean markReturnPicked(UUID lotId, UUID orderId, Instant pickedAt) {
        return jdbc.sql("""
                        UPDATE quarantine_lot SET return_order_id = ?, return_picked_at = ?, updated_at = now(),
                            updated_by = NULL, version = version + 1
                        WHERE id = ? AND status = 'RETURN_REQUESTED' AND return_order_id IS NULL""")
                .params(orderId, Timestamp.from(pickedAt), lotId)
                .update() == 1;
    }

    /** {@code QUARANTINED -> PICKED}: the units of the lot leave their location. A QUANTITY lot has none. */
    List<UUID> pickUnits(Lot lot, UUID orderId, Instant pickedAt) {
        List<UUID> picked = jdbc.sql("""
                        UPDATE inventory_unit SET status = 'PICKED', location_id = NULL, outbound_order_id = ?,
                            updated_at = now(), updated_by = NULL, version = version + 1
                        WHERE quarantine_lot_id = ? AND status = 'QUARANTINED'
                        RETURNING id""")
                .params(orderId, lot.id())
                .query(UUID.class)
                .list();
        picked.forEach(unitId -> insertReturnHistory(lot, unitId, "QUARANTINED", "PICKED", "PICKED", orderId,
                pickedAt));
        return picked;
    }

    /**
     * @return false if the lot was not picked by this order or is not waiting for its return (nothing changed)
     */
    boolean markReturned(UUID lotId, ReturnShipment shipment) {
        return jdbc.sql("""
                        UPDATE quarantine_lot SET status = 'RETURNED', returned_at = ?, return_carrier = ?,
                            return_tracking_number = ?, updated_at = now(), updated_by = NULL, version = version + 1
                        WHERE id = ? AND status = 'RETURN_REQUESTED' AND return_order_id = ?""")
                .params(Timestamp.from(shipment.shippedAt()), shipment.carrier(), shipment.trackingNumber(), lotId,
                        shipment.orderId())
                .update() == 1;
    }

    /** {@code PACKED -> RETURNED_TO_SELLER}, for the listed units of the lot that the order picked. */
    List<UUID> returnUnits(Lot lot, List<UUID> unitIds, ReturnShipment shipment) {
        List<UUID> returned = jdbc.sql("""
                        UPDATE inventory_unit SET status = 'RETURNED_TO_SELLER', updated_at = now(), updated_by = NULL,
                            version = version + 1
                        WHERE id IN (:ids) AND quarantine_lot_id = :lot AND outbound_order_id = :order
                            AND status = 'PACKED'
                        RETURNING id""")
                .param("ids", unitIds).param("lot", lot.id()).param("order", shipment.orderId())
                .query(UUID.class)
                .list();
        returned.forEach(unitId -> insertReturnHistory(lot, unitId, "PACKED", "RETURNED_TO_SELLER",
                "RETURN_SHIPPED", shipment.orderId(), shipment.shippedAt()));
        return returned;
    }

    private void insertReturnHistory(Lot lot, UUID unitId, String from, String to, String cause, UUID orderId,
                                     Instant at) {
        jdbc.sql("""
                        INSERT INTO inventory_unit_history (id, unit_id, seller_id, from_status, to_status,
                                                            warehouse_id, cause, cause_id, occurred_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(Ids.newId(), unitId, lot.sellerId(), from, to, lot.warehouseId(), cause, orderId,
                        Timestamp.from(at))
                .update();
    }

    /** The lot's quantity leaves the seller's quarantined total, with its ledger row. */
    void removeReturned(Lot lot, ReturnShipment shipment) {
        jdbc.sql("""
                        UPDATE product_stock SET quarantined = quarantined - ?, updated_at = now(), updated_by = NULL,
                            version = version + 1
                        WHERE product_id = ?""")
                .params(lot.quantity(), lot.productId())
                .update();
        jdbc.sql("""
                        INSERT INTO stock_movement (id, seller_id, product_id, warehouse_id, location_id,
                                                    quarantine_lot_id, movement_type, quarantined_delta, source_type,
                                                    source_id, occurred_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'QUARANTINE_RETURNED', ?, 'FULFILLMENT_ORDER', ?, ?)""")
                .params(Ids.newId(), lot.sellerId(), lot.productId(), lot.warehouseId(), lot.locationId(), lot.id(),
                        -lot.quantity(), shipment.orderId(), Timestamp.from(shipment.shippedAt()))
                .update();
    }

    List<Unit> units(UUID lotId) {
        return jdbc.sql("""
                        SELECT id, barcode, manufacturer_serial, quarantine_reason_code FROM inventory_unit
                        WHERE quarantine_lot_id = ? ORDER BY barcode""")
                .param(lotId)
                .query((rs, row) -> new Unit(rs.getObject("id", UUID.class), rs.getString("barcode"),
                        rs.getString("manufacturer_serial"), rs.getString("quarantine_reason_code")))
                .list();
    }
}
