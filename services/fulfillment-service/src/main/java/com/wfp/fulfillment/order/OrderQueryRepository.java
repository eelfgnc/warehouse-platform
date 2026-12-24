package com.wfp.fulfillment.order;

import com.wfp.fulfillment.order.dto.FulfillmentOrderSummaryResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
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

/** The seller list of UC-FULFILLMENT-002. It reads no warehouse column and of the recipient only name and country. */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class OrderQueryRepository {

    /** Null (or empty) means "not filtered". */
    record Filter(UUID sellerId, List<OrderStatus> statuses, OrderType type, String search, Instant createdFrom,
                  Instant createdTo) {
    }

    private final JdbcClient jdbc;

    Page<FulfillmentOrderSummaryResponse> search(Filter filter, boolean ascending, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        List<String> conditions = new ArrayList<>();
        if (filter.sellerId() != null) {
            conditions.add("seller_id = :seller");
            params.put("seller", filter.sellerId());
        }
        if (filter.statuses() != null && !filter.statuses().isEmpty()) {
            conditions.add("status IN (:statuses)");
            params.put("statuses", filter.statuses().stream().map(Enum::name).toList());
        }
        if (filter.type() != null) {
            conditions.add("order_type = :type");
            params.put("type", filter.type().name());
        }
        if (filter.search() != null) {
            // exact matches only (A2)
            conditions.add("(order_number = :number OR external_order_reference = :reference)");
            params.put("number", filter.search().toUpperCase(Locale.ROOT));
            params.put("reference", filter.search());
        }
        if (filter.createdFrom() != null) {
            conditions.add("created_at >= :from");
            params.put("from", Timestamp.from(filter.createdFrom()));
        }
        if (filter.createdTo() != null) {
            conditions.add("created_at < :to");
            params.put("to", Timestamp.from(filter.createdTo()));
        }
        String where = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        long total = jdbc.sql("SELECT count(*) FROM fulfillment_order" + where).params(params)
                .query(Long.class).single();

        String order = ascending ? "created_at ASC, id ASC" : "created_at DESC, id DESC";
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
