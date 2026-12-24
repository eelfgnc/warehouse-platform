package com.wfp.fulfillment.order;

import com.wfp.fulfillment.order.dto.FulfillmentOrderSummaryResponse;
import com.wfp.fulfillment.order.dto.StaffFulfillmentOrderSummaryResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The order lists. The seller list (UC-FULFILLMENT-002) reads no warehouse column and of the recipient only name and
 * country; the staff list (UC-FULFILLMENT-009) is limited to warehouses and reads of the recipient only the country.
 * A page is one query, whatever its size.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class OrderQueryRepository {

    /** Null (or empty) means "not filtered". */
    record Filter(UUID sellerId, List<OrderStatus> statuses, OrderType type, String search, Instant createdFrom,
                  Instant createdTo) {
    }

    /**
     * Null (or empty statuses) means "not filtered", except for the warehouses: null is every order, also those
     * without a warehouse, and an empty set is none.
     */
    record StaffFilter(UUID sellerId, List<OrderStatus> statuses, OrderType type, String search,
                       Set<UUID> warehouseIds) {
    }

    /** A statement with its parameters. */
    record Query(String sql, Map<String, Object> params) {
    }

    private final JdbcClient jdbc;

    Page<FulfillmentOrderSummaryResponse> search(Filter filter, boolean ascending, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        List<String> conditions = conditions(filter.sellerId(), filter.statuses(), filter.type(), filter.search(),
                params);
        if (filter.createdFrom() != null) {
            conditions.add("created_at >= :from");
            params.put("from", Timestamp.from(filter.createdFrom()));
        }
        if (filter.createdTo() != null) {
            conditions.add("created_at < :to");
            params.put("to", Timestamp.from(filter.createdTo()));
        }
        String where = where(conditions);
        long total = count(where, params);

        String order = order(ascending);
        params.put("size", size);
        params.put("offset", Math.multiplyExact(page, size));
        // the page is cut first, so lines are only counted for its rows
        List<FulfillmentOrderSummaryResponse> content = jdbc.sql("""
                        SELECT o.*, r.name AS recipient_name, r.country AS recipient_country,
                               (SELECT count(*) FROM fulfillment_order_line l WHERE l.order_id = o.id) AS line_count
                        FROM (SELECT id, order_number, order_type, status, external_order_reference, sales_channel,
                                     created_at, updated_at, version
                              FROM fulfillment_order%s ORDER BY %s LIMIT :size OFFSET :offset) o
                        JOIN fulfillment_order_recipient r ON r.order_id = o.id
                        ORDER BY %s
                        """.formatted(where, order, order))
                .params(params).query(OrderQueryRepository::summary).list();
        return new PageImpl<>(content, PageRequest.of(page, size), total);
    }

    Page<StaffFulfillmentOrderSummaryResponse> searchForStaff(StaffFilter filter, boolean ascending, int page,
                                                              int size) {
        if (filter.warehouseIds() != null && filter.warehouseIds().isEmpty()) {
            return new PageImpl<>(List.of(), PageRequest.of(page, size), 0);
        }
        Map<String, Object> params = new HashMap<>();
        long total = count(staffWhere(filter, params), params);
        Query query = staffPage(filter, ascending, page, size);
        List<StaffFulfillmentOrderSummaryResponse> content = jdbc.sql(query.sql()).params(query.params())
                .query(OrderQueryRepository::staffSummary).list();
        return new PageImpl<>(content, PageRequest.of(page, size), total);
    }

    /** The statement of one page of the staff list, apart so that a test can look at its plan. */
    static Query staffPage(StaffFilter filter, boolean ascending, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        String where = staffWhere(filter, params);
        String order = order(ascending);
        params.put("size", size);
        params.put("offset", Math.multiplyExact(page, size));
        return new Query("""
                SELECT o.*, r.country AS recipient_country, l.line_count, l.total_quantity
                FROM (SELECT id, order_number, order_type, status, seller_id, warehouse_id,
                             external_order_reference, created_at, ready_for_picking_at, updated_at, version
                      FROM fulfillment_order%s ORDER BY %s LIMIT :size OFFSET :offset) o
                JOIN fulfillment_order_recipient r ON r.order_id = o.id
                CROSS JOIN LATERAL (SELECT count(*) AS line_count, sum(quantity) AS total_quantity
                                    FROM fulfillment_order_line WHERE order_id = o.id) l
                ORDER BY %s
                """.formatted(where, order, order), params);
    }

    private static String staffWhere(StaffFilter filter, Map<String, Object> params) {
        List<String> conditions = conditions(filter.sellerId(), filter.statuses(), filter.type(), filter.search(),
                params);
        if (filter.warehouseIds() != null) {
            conditions.add("warehouse_id IN (:warehouses)");
            params.put("warehouses", filter.warehouseIds());
        }
        return where(conditions);
    }

    private static List<String> conditions(UUID sellerId, List<OrderStatus> statuses, OrderType type, String search,
                                           Map<String, Object> params) {
        List<String> conditions = new ArrayList<>();
        if (sellerId != null) {
            conditions.add("seller_id = :seller");
            params.put("seller", sellerId);
        }
        if (statuses != null && !statuses.isEmpty()) {
            conditions.add("status IN (:statuses)");
            params.put("statuses", statuses.stream().map(Enum::name).toList());
        }
        if (type != null) {
            conditions.add("order_type = :type");
            params.put("type", type.name());
        }
        if (search != null) {
            // exact matches only (A2 of UC-002, A4 of UC-009)
            conditions.add("(order_number = :number OR external_order_reference = :reference)");
            params.put("number", search.toUpperCase(Locale.ROOT));
            params.put("reference", search);
        }
        return conditions;
    }

    private static String where(List<String> conditions) {
        return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
    }

    private long count(String where, Map<String, Object> params) {
        return jdbc.sql("SELECT count(*) FROM fulfillment_order" + where).params(params).query(Long.class).single();
    }

    private static String order(boolean ascending) {
        return ascending ? "created_at ASC, id ASC" : "created_at DESC, id DESC";
    }

    private static StaffFulfillmentOrderSummaryResponse staffSummary(ResultSet rs, int row) throws SQLException {
        Timestamp readyAt = rs.getTimestamp("ready_for_picking_at");
        return new StaffFulfillmentOrderSummaryResponse(rs.getObject("id", UUID.class), rs.getString("order_number"),
                OrderType.valueOf(rs.getString("order_type")), OrderStatus.valueOf(rs.getString("status")),
                rs.getObject("seller_id", UUID.class), rs.getObject("warehouse_id", UUID.class),
                rs.getString("external_order_reference"), rs.getInt("line_count"), rs.getInt("total_quantity"),
                new StaffFulfillmentOrderSummaryResponse.Recipient(rs.getString("recipient_country")),
                rs.getTimestamp("created_at").toInstant(), readyAt == null ? null : readyAt.toInstant(),
                rs.getTimestamp("updated_at").toInstant(), rs.getLong("version"));
    }

    private static FulfillmentOrderSummaryResponse summary(ResultSet rs, int row) throws SQLException {
        return new FulfillmentOrderSummaryResponse(rs.getObject("id", UUID.class), rs.getString("order_number"),
                OrderType.valueOf(rs.getString("order_type")), OrderStatus.valueOf(rs.getString("status")),
                rs.getString("external_order_reference"), rs.getString("sales_channel"),
                new FulfillmentOrderSummaryResponse.Recipient(rs.getString("recipient_name"),
                        rs.getString("recipient_country")),
                rs.getInt("line_count"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(), rs.getLong("version"));
    }
}
