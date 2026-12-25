package com.wfp.inventory.stockitem;

import com.wfp.inventory.common.security.WarehouseScope;
import com.wfp.inventory.readmodel.TrackingMode;
import com.wfp.inventory.stockitem.dto.StockItemResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Staff reads of stock items. A page is one query plus one count, whatever its size. */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockItemQueryRepository {

    /** Null means "not filtered"; the scope is always applied. */
    record Filter(UUID warehouseId, UUID locationId, UUID productId, UUID sellerId, boolean includeEmpty,
                  WarehouseScope scope) {
    }

    /** A statement with its parameters. */
    record Query(String sql, Map<String, Object> params) {
    }

    // left joins: stock is shown even while a read model has no row for its product or location
    private static final String SELECT = """
            SELECT s.id, s.product_id, p.sku, s.seller_id, s.tracking_mode, s.warehouse_id, s.location_id,
                   l.code AS location_code, s.on_hand, s.reserved, s.available, s.last_movement_at
            FROM stock_item s
            LEFT JOIN product_summary p ON p.product_id = s.product_id
            LEFT JOIN location_summary l ON l.location_id = s.location_id""";

    private final JdbcClient jdbc;

    /** @param orderBy built from the sort whitelist of the service, never from the request text */
    Page<StockItemResponse> search(Filter filter, String orderBy, int page, int size) {
        var pageable = PageRequest.of(page, size);
        if (filter.scope().isNone()) {
            return new PageImpl<>(List.of(), pageable, 0);
        }
        Map<String, Object> params = new HashMap<>();
        String where = where(filter, params);
        long total = jdbc.sql("SELECT count(*) FROM stock_item s" + where)
                .params(params).query(Long.class).single();
        Query query = page(filter, orderBy, page, size);
        List<StockItemResponse> content = jdbc.sql(query.sql()).params(query.params())
                .query(StockItemQueryRepository::item).list();
        return new PageImpl<>(content, pageable, total);
    }

    /** The statement of one page, apart so that a test can look at its plan. The scope must not be empty. */
    static Query page(Filter filter, String orderBy, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        String where = where(filter, params);
        params.put("size", size);
        params.put("offset", Math.multiplyExact(page, size));
        return new Query(SELECT + where + " ORDER BY " + orderBy + " LIMIT :size OFFSET :offset", params);
    }

    private static String where(Filter filter, Map<String, Object> params) {
        List<String> conditions = new ArrayList<>();
        if (!filter.scope().isUnrestricted()) {
            conditions.add("s.warehouse_id IN (:scope)");
            params.put("scope", filter.scope().warehouseIds());
        }
        if (filter.warehouseId() != null) {
            conditions.add("s.warehouse_id = :warehouse");
            params.put("warehouse", filter.warehouseId());
        }
        if (filter.locationId() != null) {
            conditions.add("s.location_id = :location");
            params.put("location", filter.locationId());
        }
        if (filter.productId() != null) {
            conditions.add("s.product_id = :product");
            params.put("product", filter.productId());
        }
        if (filter.sellerId() != null) {
            conditions.add("s.seller_id = :seller");
            params.put("seller", filter.sellerId());
        }
        if (!filter.includeEmpty()) {
            conditions.add("(s.on_hand > 0 OR s.reserved > 0)");
        }
        return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
    }

    private static StockItemResponse item(ResultSet rs, int row) throws SQLException {
        Timestamp lastMovement = rs.getTimestamp("last_movement_at");
        return new StockItemResponse(rs.getObject("id", UUID.class), rs.getObject("product_id", UUID.class),
                rs.getString("sku"), rs.getObject("seller_id", UUID.class),
                TrackingMode.valueOf(rs.getString("tracking_mode")), rs.getObject("warehouse_id", UUID.class),
                rs.getObject("location_id", UUID.class), rs.getString("location_code"), rs.getInt("on_hand"),
                rs.getInt("reserved"), rs.getInt("available"),
                lastMovement == null ? null : lastMovement.toInstant());
    }
}
