package com.wfp.inventory.move;

import com.wfp.inventory.common.security.WarehouseScope;
import com.wfp.inventory.move.dto.MoveUnit;
import com.wfp.inventory.move.dto.StockMoveDetailResponse;
import com.wfp.inventory.move.dto.StockMoveResponse;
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

/** Reads of moves, limited to the caller's warehouses. */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockMoveQueryRepository {

    /** Null means "not filtered"; the scope is always applied. {@code from} is inclusive, {@code to} exclusive. */
    record Filter(UUID warehouseId, UUID productId, UUID locationId, Instant from, Instant to, WarehouseScope scope) {
    }

    private static final String SELECT = """
            SELECT m.id, m.product_id, m.sku, m.seller_id, m.warehouse_id, m.from_location_id,
                   f.code AS from_code, m.to_location_id, t.code AS to_code, m.quantity, m.created_by, m.moved_at, m.note
            FROM stock_move m
            LEFT JOIN location_summary f ON f.location_id = m.from_location_id
            LEFT JOIN location_summary t ON t.location_id = m.to_location_id""";

    private final JdbcClient jdbc;

    /** @param orderBy built from the sort whitelist of the service, never from the request text */
    Page<StockMoveResponse> search(Filter filter, String orderBy, int page, int size) {
        var pageable = PageRequest.of(page, size);
        if (filter.scope().isNone()) {
            return new PageImpl<>(List.of(), pageable, 0);
        }
        Map<String, Object> params = new HashMap<>();
        String where = where(filter, params);
        long total = jdbc.sql("SELECT count(*) FROM stock_move m" + where)
                .params(params).query(Long.class).single();
        params.put("size", size);
        params.put("offset", Math.multiplyExact(page, size));
        List<StockMoveResponse> content = jdbc
                .sql(SELECT + where + " ORDER BY " + orderBy + " LIMIT :size OFFSET :offset")
                .params(params).query(StockMoveQueryRepository::summary).list();
        return new PageImpl<>(content, pageable, total);
    }

    /** Empty for an unknown move and for one outside the scope. */
    Optional<StockMoveDetailResponse> find(WarehouseScope scope, UUID moveId) {
        return jdbc.sql(SELECT + " WHERE m.id = ?").param(moveId)
                .query((rs, row) -> detail(rs))
                .optional()
                .filter(found -> scope.canAccess(found.warehouseId()));
    }

    private static String where(Filter filter, Map<String, Object> params) {
        List<String> conditions = new ArrayList<>();
        if (!filter.scope().isUnrestricted()) {
            conditions.add("m.warehouse_id IN (:scope)");
            params.put("scope", filter.scope().warehouseIds());
        }
        if (filter.warehouseId() != null) {
            conditions.add("m.warehouse_id = :warehouse");
            params.put("warehouse", filter.warehouseId());
        }
        if (filter.productId() != null) {
            conditions.add("m.product_id = :product");
            params.put("product", filter.productId());
        }
        if (filter.locationId() != null) {
            conditions.add("(m.from_location_id = :location OR m.to_location_id = :location)");
            params.put("location", filter.locationId());
        }
        if (filter.from() != null) {
            conditions.add("m.created_at >= :from");
            params.put("from", Timestamp.from(filter.from()));
        }
        if (filter.to() != null) {
            conditions.add("m.created_at < :to");
            params.put("to", Timestamp.from(filter.to()));
        }
        return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
    }

    private static StockMoveResponse summary(ResultSet rs, int row) throws SQLException {
        return new StockMoveResponse(rs.getObject("id", UUID.class), rs.getObject("product_id", UUID.class),
                rs.getString("sku"), rs.getObject("seller_id", UUID.class),
                rs.getObject("warehouse_id", UUID.class), rs.getObject("from_location_id", UUID.class),
                rs.getString("from_code"), rs.getObject("to_location_id", UUID.class), rs.getString("to_code"),
                rs.getInt("quantity"), rs.getObject("created_by", UUID.class),
                rs.getTimestamp("moved_at").toInstant());
    }

    private StockMoveDetailResponse detail(ResultSet rs) throws SQLException {
        var m = summary(rs, 0);
        List<MoveUnit> units = jdbc.sql("""
                        SELECT u.id, u.barcode FROM stock_move_unit mu
                        JOIN inventory_unit u ON u.id = mu.unit_id
                        WHERE mu.move_id = ? ORDER BY u.barcode""")
                .param(m.moveId())
                .query((unit, row) -> new MoveUnit(unit.getObject("id", UUID.class), unit.getString("barcode")))
                .list();
        return new StockMoveDetailResponse(m.moveId(), m.productId(), m.sku(), m.sellerId(), m.warehouseId(),
                m.fromLocationId(), m.fromLocationCode(), m.toLocationId(), m.toLocationCode(), m.quantity(),
                m.movedByUserId(), m.movedAt(), rs.getString("note"), units);
    }
}
