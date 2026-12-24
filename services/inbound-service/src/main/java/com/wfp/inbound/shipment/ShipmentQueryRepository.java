package com.wfp.inbound.shipment;

import com.wfp.inbound.shipment.dto.ShipmentSummaryResponse;
import com.wfp.inbound.shipment.dto.StaffShipmentSummaryResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The lists of UC-INBOUND-006 (seller) and 007 (staff). */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ShipmentQueryRepository {

    /** Null (or empty) means "not filtered". */
    record Filter(UUID sellerId, List<ShipmentStatus> statuses, String numberPrefix, Instant createdFrom,
                  Instant createdTo) {
    }

    /** Null (or empty) means "not filtered", except {@code warehouseIds}: null is every warehouse, empty is none. */
    record StaffFilter(Set<UUID> warehouseIds, UUID sellerId, List<ShipmentStatus> statuses, String numberPrefix,
                       LocalDate arrivalFrom, LocalDate arrivalTo) {
    }

    private final JdbcClient jdbc;

    Page<ShipmentSummaryResponse> search(Filter filter, ShipmentSort sort, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        List<String> conditions = new ArrayList<>();
        common(conditions, params, filter.sellerId(), filter.statuses(), filter.numberPrefix());
        if (filter.createdFrom() != null) {
            conditions.add("created_at >= :from");
            params.put("from", Timestamp.from(filter.createdFrom()));
        }
        if (filter.createdTo() != null) {
            conditions.add("created_at < :to");
            params.put("to", Timestamp.from(filter.createdTo()));
        }
        return page(conditions, params, sort, page, size, "", "", ShipmentQueryRepository::summary);
    }

    Page<StaffShipmentSummaryResponse> search(StaffFilter filter, ShipmentSort sort, int page, int size) {
        if (filter.warehouseIds() != null && filter.warehouseIds().isEmpty()) {
            return new PageImpl<>(List.of(), PageRequest.of(page, size), 0);
        }
        Map<String, Object> params = new HashMap<>();
        List<String> conditions = new ArrayList<>();
        // drafts, also cancelled ones, are never shown to staff (PO-8)
        conditions.add("submitted_at IS NOT NULL");
        common(conditions, params, filter.sellerId(), filter.statuses(), filter.numberPrefix());
        if (filter.warehouseIds() != null) {
            conditions.add("warehouse_id IN (:warehouses)");
            params.put("warehouses", filter.warehouseIds());
        }
        if (filter.arrivalFrom() != null) {
            conditions.add("expected_arrival_date >= :arrivalFrom");
            params.put("arrivalFrom", filter.arrivalFrom());
        }
        if (filter.arrivalTo() != null) {
            conditions.add("expected_arrival_date < :arrivalTo");
            params.put("arrivalTo", filter.arrivalTo());
        }
        return page(conditions, params, sort, page, size, ", w.code AS warehouse_code",
                "LEFT JOIN warehouse_summary w ON w.warehouse_id = s.warehouse_id",
                ShipmentQueryRepository::staffSummary);
    }

    private <T> Page<T> page(List<String> conditions, Map<String, Object> params, ShipmentSort sort, int page, int size,
                             String columns, String join, RowMapper<T> mapper) {
        String where = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        long total = jdbc.sql("SELECT count(*) FROM inbound_shipment" + where).params(params)
                .query(Long.class).single();

        params.put("size", size);
        params.put("offset", Math.multiplyExact(page, size));
        // the page is cut first, so lines are only counted for its rows
        List<T> content = jdbc.sql("""
                        SELECT s.*, l.line_count, l.total_quantity%s
                        FROM (SELECT * FROM inbound_shipment%s ORDER BY %s LIMIT :size OFFSET :offset) s
                        CROSS JOIN LATERAL (
                            SELECT count(*) AS line_count, COALESCE(sum(expected_quantity), 0) AS total_quantity
                            FROM inbound_shipment_line WHERE shipment_id = s.id) l
                        %s
                        ORDER BY %s
                        """.formatted(columns, where, sort.sql(), join, sort.sql()))
                .params(params).query(mapper).list();
        return new PageImpl<>(content, PageRequest.of(page, size), total);
    }

    private static void common(List<String> conditions, Map<String, Object> params, UUID sellerId,
                               List<ShipmentStatus> statuses, String numberPrefix) {
        if (sellerId != null) {
            conditions.add("seller_id = :seller");
            params.put("seller", sellerId);
        }
        if (statuses != null && !statuses.isEmpty()) {
            conditions.add("status IN (:statuses)");
            params.put("statuses", statuses.stream().map(Enum::name).toList());
        }
        if (numberPrefix != null) {
            conditions.add("shipment_number LIKE :prefix");
            params.put("prefix", escapeLike(numberPrefix.toUpperCase(Locale.ROOT)) + "%");
        }
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static ShipmentSummaryResponse summary(ResultSet rs, int row) throws SQLException {
        return new ShipmentSummaryResponse(rs.getObject("id", UUID.class), rs.getString("shipment_number"),
                ShipmentStatus.valueOf(rs.getString("status")), rs.getObject("expected_arrival_date", LocalDate.class),
                rs.getInt("line_count"), rs.getLong("total_quantity"), rs.getObject("has_discrepancy", Boolean.class),
                instant(rs, "created_at"), instant(rs, "submitted_at"), instant(rs, "completed_at"),
                rs.getLong("version"));
    }

    private static StaffShipmentSummaryResponse staffSummary(ResultSet rs, int row) throws SQLException {
        return new StaffShipmentSummaryResponse(rs.getObject("id", UUID.class), rs.getString("shipment_number"),
                rs.getObject("seller_id", UUID.class), rs.getObject("warehouse_id", UUID.class),
                rs.getString("warehouse_code"), ShipmentStatus.valueOf(rs.getString("status")),
                rs.getObject("expected_arrival_date", LocalDate.class), rs.getInt("line_count"),
                rs.getLong("total_quantity"), rs.getObject("has_discrepancy", Boolean.class), rs.getLong("version"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
