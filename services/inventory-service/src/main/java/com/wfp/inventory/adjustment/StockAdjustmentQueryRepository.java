package com.wfp.inventory.adjustment;

import com.wfp.inventory.adjustment.dto.AdjustmentUnit;
import com.wfp.inventory.adjustment.dto.SellerAdjustmentResponse;
import com.wfp.inventory.adjustment.dto.StockAdjustmentDetailResponse;
import com.wfp.inventory.adjustment.dto.StockAdjustmentResponse;
import com.wfp.inventory.common.security.WarehouseScope;
import com.wfp.inventory.quarantine.RejectionReason;
import com.wfp.inventory.unit.UnitStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Reads of adjustments: the staff list and detail, limited to the caller's warehouses, and the seller's history, which
 * selects no warehouse, location, staff or text column at all (ADR-0017 C).
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockAdjustmentQueryRepository {

    /** Null means "not filtered"; the scope is always applied. {@code from} is inclusive, {@code to} exclusive. */
    record Filter(UUID warehouseId, UUID productId, UUID sellerId, AdjustmentReason reason, Instant from, Instant to,
                  WarehouseScope scope) {
    }

    private static final String SELECT = """
            SELECT a.id, a.product_id, a.sku, a.seller_id, a.warehouse_id, a.location_id, l.code AS location_code,
                   a.quantity_delta, a.reason_code, a.damage_reason_code, a.quarantine_lot_id, a.created_by,
                   a.adjusted_at, a.note, a.seller_note, a.quarantine_location_id
            FROM stock_adjustment a
            LEFT JOIN location_summary l ON l.location_id = a.location_id""";

    private final JdbcClient jdbc;

    /** @param orderBy built from the sort whitelist of the service, never from the request text */
    Page<StockAdjustmentResponse> search(Filter filter, String orderBy, int page, int size) {
        var pageable = PageRequest.of(page, size);
        if (filter.scope().isNone()) {
            return new PageImpl<>(List.of(), pageable, 0);
        }
        Map<String, Object> params = new HashMap<>();
        String where = where(filter, params);
        long total = jdbc.sql("SELECT count(*) FROM stock_adjustment a" + where)
                .params(params).query(Long.class).single();
        params.put("size", size);
        params.put("offset", Math.multiplyExact(page, size));
        List<StockAdjustmentResponse> content = jdbc
                .sql(SELECT + where + " ORDER BY " + orderBy + " LIMIT :size OFFSET :offset")
                .params(params).query(StockAdjustmentQueryRepository::summary).list();
        return new PageImpl<>(content, pageable, total);
    }

    /** Empty for an unknown adjustment and for one outside the scope. */
    Optional<StockAdjustmentDetailResponse> find(WarehouseScope scope, UUID adjustmentId) {
        return jdbc.sql(SELECT + " WHERE a.id = ?").param(adjustmentId)
                .query((rs, row) -> detail(rs))
                .optional()
                .filter(found -> scope.canAccess(found.warehouseId()));
    }

    /**
     * The corrections of a product, newest first.
     *
     * @param sellerId null for an admin
     */
    Page<SellerAdjustmentResponse> ofProduct(UUID sellerId, UUID productId, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        String where = " WHERE product_id = :product";
        params.put("product", productId);
        if (sellerId != null) {
            where += " AND seller_id = :seller";
            params.put("seller", sellerId);
        }
        long total = jdbc.sql("SELECT count(*) FROM stock_adjustment" + where)
                .params(params).query(Long.class).single();
        params.put("size", size);
        params.put("offset", Math.multiplyExact(page, size));
        List<SellerAdjustmentResponse> content = jdbc.sql("""
                        SELECT id, quantity_delta, reason_code, damage_reason_code, adjusted_at
                        FROM stock_adjustment""" + where
                        + " ORDER BY created_at DESC, id DESC LIMIT :size OFFSET :offset")
                .params(params)
                .query((rs, row) -> new SellerAdjustmentResponse(rs.getObject("id", UUID.class),
                        rs.getInt("quantity_delta"), AdjustmentReason.valueOf(rs.getString("reason_code")),
                        damageReason(rs), rs.getTimestamp("adjusted_at").toInstant()))
                .list();
        return new PageImpl<>(content, PageRequest.of(page, size), total);
    }

    private static String where(Filter filter, Map<String, Object> params) {
        List<String> conditions = new ArrayList<>();
        if (!filter.scope().isUnrestricted()) {
            conditions.add("a.warehouse_id IN (:scope)");
            params.put("scope", filter.scope().warehouseIds());
        }
        if (filter.warehouseId() != null) {
            conditions.add("a.warehouse_id = :warehouse");
            params.put("warehouse", filter.warehouseId());
        }
        if (filter.productId() != null) {
            conditions.add("a.product_id = :product");
            params.put("product", filter.productId());
        }
        if (filter.sellerId() != null) {
            conditions.add("a.seller_id = :seller");
            params.put("seller", filter.sellerId());
        }
        if (filter.reason() != null) {
            conditions.add("a.reason_code = :reason");
            params.put("reason", filter.reason().name());
        }
        if (filter.from() != null) {
            conditions.add("a.created_at >= :from");
            params.put("from", Timestamp.from(filter.from()));
        }
        if (filter.to() != null) {
            conditions.add("a.created_at < :to");
            params.put("to", Timestamp.from(filter.to()));
        }
        return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
    }

    private static StockAdjustmentResponse summary(ResultSet rs, int row) throws SQLException {
        return new StockAdjustmentResponse(rs.getObject("id", UUID.class), rs.getObject("product_id", UUID.class),
                rs.getString("sku"), rs.getObject("seller_id", UUID.class),
                rs.getObject("warehouse_id", UUID.class), rs.getObject("location_id", UUID.class),
                rs.getString("location_code"), rs.getInt("quantity_delta"),
                AdjustmentReason.valueOf(rs.getString("reason_code")), damageReason(rs),
                rs.getObject("quarantine_lot_id", UUID.class), rs.getObject("created_by", UUID.class),
                rs.getTimestamp("adjusted_at").toInstant());
    }

    private StockAdjustmentDetailResponse detail(ResultSet rs) throws SQLException {
        var a = summary(rs, 0);
        UUID lot = a.quarantineLotId();
        List<UUID> attachments = lot == null ? List.of() : jdbc.sql("""
                        SELECT attachment_id FROM quarantine_lot_attachment WHERE lot_id = ? ORDER BY position""")
                .param(lot).query(UUID.class).list();
        List<AdjustmentUnit> units = jdbc.sql("""
                        SELECT u.id, u.barcode, au.from_status, au.to_status FROM stock_adjustment_unit au
                        JOIN inventory_unit u ON u.id = au.unit_id
                        WHERE au.adjustment_id = ? ORDER BY u.barcode""")
                .param(a.adjustmentId())
                .query((unit, row) -> new AdjustmentUnit(unit.getObject("id", UUID.class), unit.getString("barcode"),
                        UnitStatus.valueOf(unit.getString("from_status")),
                        UnitStatus.valueOf(unit.getString("to_status"))))
                .list();
        return new StockAdjustmentDetailResponse(a.adjustmentId(), a.productId(), a.sku(), a.sellerId(),
                a.warehouseId(), a.locationId(), a.locationCode(), a.quantityDelta(), a.reasonCode(),
                a.damageReasonCode(), lot, a.adjustedByUserId(), a.adjustedAt(), rs.getString("note"),
                rs.getString("seller_note"), units, rs.getObject("quarantine_location_id", UUID.class), attachments);
    }

    private static RejectionReason damageReason(ResultSet rs) throws SQLException {
        String code = rs.getString("damage_reason_code");
        return code == null ? null : RejectionReason.valueOf(code);
    }
}
