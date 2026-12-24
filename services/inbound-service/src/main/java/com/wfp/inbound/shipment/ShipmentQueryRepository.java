package com.wfp.inbound.shipment;

import com.wfp.inbound.shipment.dto.ShipmentSummaryResponse;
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
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The seller list of UC-INBOUND-006. */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ShipmentQueryRepository {

    /** Null (or empty) means "not filtered". */
    record Filter(UUID sellerId, List<ShipmentStatus> statuses, String numberPrefix, Instant createdFrom,
                  Instant createdTo) {
    }

    private final JdbcClient jdbc;

    Page<ShipmentSummaryResponse> search(Filter filter, ShipmentSort sort, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        String where = where(filter, params);
        long total = jdbc.sql("SELECT count(*) FROM inbound_shipment" + where).params(params)
                .query(Long.class).single();

        params.put("size", size);
        params.put("offset", Math.multiplyExact(page, size));
        // the page is cut first, so lines are only counted for its rows
        List<ShipmentSummaryResponse> content = jdbc.sql("""
                        SELECT s.*, l.line_count, l.total_quantity
                        FROM (SELECT * FROM inbound_shipment%s ORDER BY %s LIMIT :size OFFSET :offset) s
                        CROSS JOIN LATERAL (
                            SELECT count(*) AS line_count, COALESCE(sum(expected_quantity), 0) AS total_quantity
                            FROM inbound_shipment_line WHERE shipment_id = s.id) l
                        ORDER BY %s
                        """.formatted(where, sort.sql(), sort.sql()))
                .params(params).query(ShipmentQueryRepository::summary).list();
        return new PageImpl<>(content, PageRequest.of(page, size), total);
    }

    private static String where(Filter f, Map<String, Object> params) {
        List<String> conditions = new ArrayList<>();
        if (f.sellerId() != null) {
            conditions.add("seller_id = :seller");
            params.put("seller", f.sellerId());
        }
        if (f.statuses() != null && !f.statuses().isEmpty()) {
            conditions.add("status IN (:statuses)");
            params.put("statuses", f.statuses().stream().map(Enum::name).toList());
        }
        if (f.numberPrefix() != null) {
            conditions.add("shipment_number LIKE :prefix");
            params.put("prefix", escapeLike(f.numberPrefix().toUpperCase(Locale.ROOT)) + "%");
        }
        if (f.createdFrom() != null) {
            conditions.add("created_at >= :from");
            params.put("from", Timestamp.from(f.createdFrom()));
        }
        if (f.createdTo() != null) {
            conditions.add("created_at < :to");
            params.put("to", Timestamp.from(f.createdTo()));
        }
        return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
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

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
