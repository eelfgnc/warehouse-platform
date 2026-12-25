package com.wfp.inventory.quarantine;

import com.wfp.inventory.common.util.Ids;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Writes of new lots. The caller holds the product lock. {@code created_by} and {@code updated_by} stay {@code NULL}:
 * system actions.
 */
@Repository
@RequiredArgsConstructor
class QuarantineLotRepository {

    record Location(UUID id, UUID warehouseId, String code) {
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
        var inspection = lot.inspection();
        var line = lot.line();
        jdbc.sql("""
                        INSERT INTO quarantine_lot (id, lot_number, seller_id, product_id, sku, tracking_mode,
                                                    warehouse_id, location_id, quantity, source_type,
                                                    source_shipment_id, source_shipment_number,
                                                    source_shipment_line_id, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'INSPECTION', ?, ?, ?, ?, ?)""")
                .params(lot.id(), lot.lotNumber(), inspection.sellerId(), line.productId(), line.sku(),
                        line.trackingMode().name(), inspection.warehouseId(), lot.location().id(),
                        line.rejectedQuantity(), inspection.shipmentId(), inspection.shipmentNumber(), line.lineId(),
                        Timestamp.from(lot.createdAt()), Timestamp.from(lot.createdAt()))
                .update();
    }

    void insertReasons(NewLot lot) {
        for (var reason : lot.line().rejections()) {
            jdbc.sql("""
                            INSERT INTO quarantine_lot_reason (id, lot_id, seller_id, reason_code, quantity, note)
                            VALUES (?, ?, ?, ?, ?, ?)""")
                    .params(Ids.newId(), lot.id(), lot.inspection().sellerId(), reason.reasonCode().name(),
                            reason.quantity(), reason.note())
                    .update();
        }
    }

    void insertAttachments(NewLot lot) {
        var ids = lot.line().attachmentIds();
        for (int position = 0; position < ids.size(); position++) {
            jdbc.sql("""
                            INSERT INTO quarantine_lot_attachment (lot_id, attachment_id, seller_id, position)
                            VALUES (?, ?, ?, ?)""")
                    .params(lot.id(), ids.get(position), lot.inspection().sellerId(), position)
                    .update();
        }
    }

    /**
     * Inserts a {@code QUARANTINED} unit with its first history entry.
     *
     * @return false if a unit with this ID or barcode exists already (nothing inserted)
     */
    boolean insertUnit(NewLot lot, InspectionCompleted.Unit unit) {
        var inspection = lot.inspection();
        int inserted = jdbc.sql("""
                        INSERT INTO inventory_unit (id, barcode, manufacturer_serial, seller_id, product_id,
                                                    warehouse_id, location_id, status, quarantine_lot_id,
                                                    quarantine_reason_code, source_shipment_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 'QUARANTINED', ?, ?, ?)
                        ON CONFLICT DO NOTHING""")
                .params(unit.unitId(), unit.barcode(), unit.manufacturerSerial(), inspection.sellerId(),
                        lot.line().productId(), inspection.warehouseId(), lot.location().id(), lot.id(),
                        unit.reasonCode() == null ? null : unit.reasonCode().name(), inspection.shipmentId())
                .update();
        if (inserted == 0) {
            return false;
        }
        jdbc.sql("""
                        INSERT INTO inventory_unit_history (id, unit_id, seller_id, to_status, warehouse_id,
                                                            location_id, cause, cause_id, occurred_at)
                        VALUES (?, ?, ?, 'QUARANTINED', ?, ?, 'INSPECTION_REJECTED', ?, ?)""")
                .params(Ids.newId(), unit.unitId(), inspection.sellerId(), inspection.warehouseId(),
                        lot.location().id(), inspection.shipmentId(), Timestamp.from(inspection.inspectedAt()))
                .update();
        return true;
    }

    void addToQuarantined(NewLot lot) {
        jdbc.sql("""
                        UPDATE product_stock SET quarantined = quarantined + ?, updated_at = now(), updated_by = NULL,
                            version = version + 1
                        WHERE product_id = ?""")
                .params(lot.line().rejectedQuantity(), lot.line().productId())
                .update();
    }

    void insertMovement(NewLot lot) {
        var inspection = lot.inspection();
        jdbc.sql("""
                        INSERT INTO stock_movement (id, seller_id, product_id, warehouse_id, location_id,
                                                    quarantine_lot_id, movement_type, quarantined_delta, source_type,
                                                    source_id, occurred_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'QUARANTINE_IN', ?, 'INBOUND_SHIPMENT', ?, ?)""")
                .params(Ids.newId(), inspection.sellerId(), lot.line().productId(), inspection.warehouseId(),
                        lot.location().id(), lot.id(), lot.line().rejectedQuantity(), inspection.shipmentId(),
                        Timestamp.from(inspection.inspectedAt()))
                .update();
    }
}
