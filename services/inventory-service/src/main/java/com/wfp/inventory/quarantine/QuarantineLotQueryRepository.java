package com.wfp.inventory.quarantine;

import com.wfp.inventory.common.security.WarehouseScope;
import com.wfp.inventory.quarantine.dto.LotReason;
import com.wfp.inventory.quarantine.dto.LotUnit;
import com.wfp.inventory.quarantine.dto.QuarantineLotDetailResponse;
import com.wfp.inventory.quarantine.dto.QuarantineLotResponse;
import com.wfp.inventory.quarantine.dto.ReturnRecipient;
import com.wfp.inventory.quarantine.dto.StaffQuarantineLotDetailResponse;
import com.wfp.inventory.quarantine.dto.StaffQuarantineLotResponse;
import com.wfp.inventory.readmodel.TrackingMode;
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
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Reads of lots. The seller statements select no warehouse, location or staff column (ADR-0017 C). A list is one query
 * plus one count, whatever its size.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class QuarantineLotQueryRepository {

    /** Null (or empty statuses) means "not filtered"; the scope is always applied. */
    record Filter(UUID sellerId, UUID productId, List<LotStatus> statuses, UUID warehouseId, WarehouseScope scope) {
    }

    private static final String SELLER_COLUMNS = """
            q.id, q.lot_number, q.product_id, q.sku, q.tracking_mode, q.quantity, q.status, q.source_type,
            q.source_shipment_number, q.created_at, q.version""";
    private static final String SELLER_DETAIL_COLUMNS = SELLER_COLUMNS + """
            , q.decision, q.decided_at, q.return_recipient_name, q.return_recipient_phone, q.return_recipient_email,
            q.return_address_line1, q.return_address_line2, q.return_address_city, q.return_address_postal_code,
            q.return_address_region, q.return_address_country, q.returned_at, q.return_carrier,
            q.return_tracking_number, q.disposed_at""";
    private static final String STAFF_COLUMNS = ", q.seller_id, q.warehouse_id, q.location_id, l.code AS location_code";
    private static final String STAFF_DETAIL_COLUMNS = STAFF_COLUMNS + """
            , q.source_shipment_id, q.source_adjustment_id, q.decided_by, q.return_order_id, q.return_picked_at,
            q.disposed_by, q.disposal_note""";
    private static final String FROM = " FROM quarantine_lot q";
    private static final String STAFF_FROM = FROM + " LEFT JOIN location_summary l ON l.location_id = q.location_id";

    private final JdbcClient jdbc;

    /** @param orderBy built from the sort whitelist of the service, never from the request text */
    Page<QuarantineLotResponse> search(Filter filter, String orderBy, int page, int size) {
        return page(SELLER_COLUMNS, FROM, filter, orderBy, page, size, QuarantineLotQueryRepository::summary);
    }

    Page<StaffQuarantineLotResponse> searchForStaff(Filter filter, String orderBy, int page, int size) {
        return page(SELLER_COLUMNS + STAFF_COLUMNS, STAFF_FROM, filter, orderBy, page, size, (rs, row) -> {
            var lot = summary(rs, row);
            return new StaffQuarantineLotResponse(lot.lotId(), lot.lotNumber(), lot.productId(), lot.sku(),
                    lot.trackingMode(), lot.quantity(), lot.status(), lot.sourceType(), lot.sourceShipmentNumber(),
                    lot.createdAt(), lot.version(), uuid(rs, "seller_id"), uuid(rs, "warehouse_id"),
                    uuid(rs, "location_id"), rs.getString("location_code"));
        });
    }

    /** @param sellerId null for an admin, who may read every seller's lot */
    Optional<QuarantineLotDetailResponse> find(UUID sellerId, UUID lotId) {
        var filter = new Filter(sellerId, null, List.of(), null, WarehouseScope.UNRESTRICTED);
        return one(SELLER_DETAIL_COLUMNS, FROM, filter, lotId, (rs, row) -> {
            var lot = summary(rs, row);
            return new QuarantineLotDetailResponse(lot.lotId(), lot.lotNumber(), lot.productId(), lot.sku(),
                    lot.trackingMode(), lot.quantity(), lot.status(), lot.sourceType(), lot.sourceShipmentNumber(),
                    lot.createdAt(), lot.version(), reasons(lotId), attachments(lotId), units(lotId), decision(rs),
                    instant(rs, "decided_at"), recipient(rs), instant(rs, "returned_at"),
                    rs.getString("return_carrier"), rs.getString("return_tracking_number"),
                    instant(rs, "disposed_at"));
        });
    }

    Optional<StaffQuarantineLotDetailResponse> findForStaff(WarehouseScope scope, UUID lotId) {
        var filter = new Filter(null, null, List.of(), null, scope);
        return one(SELLER_DETAIL_COLUMNS + STAFF_DETAIL_COLUMNS, STAFF_FROM, filter, lotId, (rs, row) -> {
            var lot = summary(rs, row);
            return new StaffQuarantineLotDetailResponse(lot.lotId(), lot.lotNumber(), lot.productId(), lot.sku(),
                    lot.trackingMode(), lot.quantity(), lot.status(), lot.sourceType(), lot.sourceShipmentNumber(),
                    lot.createdAt(), lot.version(), uuid(rs, "seller_id"), uuid(rs, "warehouse_id"),
                    uuid(rs, "location_id"), rs.getString("location_code"), uuid(rs, "source_shipment_id"),
                    uuid(rs, "source_adjustment_id"), reasons(lotId), attachments(lotId), units(lotId),
                    decision(rs), instant(rs, "decided_at"), uuid(rs, "decided_by"), recipient(rs),
                    uuid(rs, "return_order_id"), instant(rs, "return_picked_at"), instant(rs, "returned_at"),
                    rs.getString("return_carrier"), rs.getString("return_tracking_number"),
                    instant(rs, "disposed_at"), uuid(rs, "disposed_by"), rs.getString("disposal_note"));
        });
    }

    private <T> Page<T> page(String columns, String from, Filter filter, String orderBy, int page, int size,
                             RowMapper<T> mapper) {
        var pageable = PageRequest.of(page, size);
        if (filter.scope().isNone()) {
            return new PageImpl<>(List.of(), pageable, 0);
        }
        Map<String, Object> params = new HashMap<>();
        String where = where(filter, params);
        long total = jdbc.sql("SELECT count(*) FROM quarantine_lot q" + where)
                .params(params).query(Long.class).single();
        params.put("size", size);
        params.put("offset", Math.multiplyExact(page, size));
        List<T> content = jdbc.sql("SELECT " + columns + from + where + " ORDER BY " + orderBy
                        + " LIMIT :size OFFSET :offset")
                .params(params).query(mapper).list();
        return new PageImpl<>(content, pageable, total);
    }

    private <T> Optional<T> one(String columns, String from, Filter filter, UUID lotId, RowMapper<T> mapper) {
        if (filter.scope().isNone()) {
            return Optional.empty();
        }
        Map<String, Object> params = new HashMap<>();
        String where = where(filter, params);
        params.put("lot", lotId);
        return jdbc.sql("SELECT " + columns + from + where + (where.isEmpty() ? " WHERE " : " AND ") + "q.id = :lot")
                .params(params).query(mapper).optional();
    }

    private static String where(Filter filter, Map<String, Object> params) {
        List<String> conditions = new ArrayList<>();
        if (filter.sellerId() != null) {
            conditions.add("q.seller_id = :seller");
            params.put("seller", filter.sellerId());
        }
        if (filter.productId() != null) {
            conditions.add("q.product_id = :product");
            params.put("product", filter.productId());
        }
        if (!filter.statuses().isEmpty()) {
            conditions.add("q.status IN (:statuses)");
            params.put("statuses", filter.statuses().stream().map(Enum::name).toList());
        }
        if (!filter.scope().isUnrestricted()) {
            conditions.add("q.warehouse_id IN (:scope)");
            params.put("scope", filter.scope().warehouseIds());
        }
        if (filter.warehouseId() != null) {
            conditions.add("q.warehouse_id = :warehouse");
            params.put("warehouse", filter.warehouseId());
        }
        return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
    }

    private List<LotReason> reasons(UUID lotId) {
        return jdbc.sql("""
                        SELECT reason_code, quantity, note FROM quarantine_lot_reason
                        WHERE lot_id = ? ORDER BY reason_code, id""")
                .param(lotId)
                .query((rs, row) -> new LotReason(RejectionReason.valueOf(rs.getString("reason_code")),
                        rs.getInt("quantity"), rs.getString("note")))
                .list();
    }

    private List<UUID> attachments(UUID lotId) {
        return jdbc.sql("SELECT attachment_id FROM quarantine_lot_attachment WHERE lot_id = ? ORDER BY position")
                .param(lotId).query(UUID.class).list();
    }

    private List<LotUnit> units(UUID lotId) {
        return jdbc.sql("""
                        SELECT id, barcode, manufacturer_serial, quarantine_reason_code, status FROM inventory_unit
                        WHERE quarantine_lot_id = ? ORDER BY barcode""")
                .param(lotId)
                .query((rs, row) -> {
                    String reason = rs.getString("quarantine_reason_code");
                    return new LotUnit(uuid(rs, "id"), rs.getString("barcode"), rs.getString("manufacturer_serial"),
                            reason == null ? null : RejectionReason.valueOf(reason),
                            UnitStatus.valueOf(rs.getString("status")));
                })
                .list();
    }

    private static QuarantineLotResponse summary(ResultSet rs, int row) throws SQLException {
        return new QuarantineLotResponse(uuid(rs, "id"), rs.getString("lot_number"), uuid(rs, "product_id"),
                rs.getString("sku"), TrackingMode.valueOf(rs.getString("tracking_mode")), rs.getInt("quantity"),
                LotStatus.valueOf(rs.getString("status")), LotSource.valueOf(rs.getString("source_type")),
                rs.getString("source_shipment_number"), instant(rs, "created_at"), rs.getLong("version"));
    }

    private static LotDecision decision(ResultSet rs) throws SQLException {
        String decision = rs.getString("decision");
        return decision == null ? null : LotDecision.valueOf(decision);
    }

    /** The columns are set only after the decision {@code RETURN_TO_SELLER} (database check). */
    private static ReturnRecipient recipient(ResultSet rs) throws SQLException {
        if (decision(rs) != LotDecision.RETURN_TO_SELLER) {
            return null;
        }
        return new ReturnRecipient(rs.getString("return_recipient_name"), rs.getString("return_recipient_phone"),
                rs.getString("return_recipient_email"),
                new ReturnRecipient.Address(rs.getString("return_address_line1"),
                        rs.getString("return_address_line2"), rs.getString("return_address_city"),
                        rs.getString("return_address_postal_code"), rs.getString("return_address_region"),
                        rs.getString("return_address_country")));
    }

    private static UUID uuid(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, UUID.class);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
