package com.wfp.inventory.unit;

import com.wfp.inventory.unit.dto.UnitDetailResponse.HistoryEntry;
import com.wfp.inventory.unit.dto.UnitResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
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
 * Seller reads of serialized units. No warehouse, location, reservation or actor column is selected (ADR-0017 C). A
 * page is one query plus one count, whatever its size.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class InventoryUnitQueryRepository {

    /** Null (or empty statuses) means "not filtered". */
    record Filter(UUID sellerId, UUID productId, List<UnitStatus> statuses, String barcode) {
    }

    /** A statement with its parameters. */
    record Query(String sql, Map<String, Object> params) {
    }

    // left join: a unit is shown even while the product read model has no row for it
    private static final String SELECT = """
            SELECT u.id, u.barcode, u.manufacturer_serial, u.product_id, p.sku, u.status, u.updated_at
            FROM inventory_unit u
            LEFT JOIN product_summary p ON p.product_id = u.product_id""";

    private final JdbcClient jdbc;

    /** @param orderBy built from the sort whitelist of the service, never from the request text */
    Page<UnitResponse> search(Filter filter, String orderBy, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        String where = where(filter, params);
        long total = jdbc.sql("SELECT count(*) FROM inventory_unit u" + where)
                .params(params).query(Long.class).single();
        Query query = page(filter, orderBy, page, size);
        List<UnitResponse> content = jdbc.sql(query.sql()).params(query.params())
                .query(InventoryUnitQueryRepository::unit).list();
        return new PageImpl<>(content, PageRequest.of(page, size), total);
    }

    /** The statement of one page, apart so that a test can look at its plan. */
    static Query page(Filter filter, String orderBy, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        String where = where(filter, params);
        params.put("size", size);
        params.put("offset", Math.multiplyExact(page, size));
        return new Query(SELECT + where + " ORDER BY " + orderBy + " LIMIT :size OFFSET :offset", params);
    }

    /** @param sellerId null for an admin, who may read every seller's unit */
    Optional<UnitResponse> find(UUID sellerId, UUID unitId) {
        Map<String, Object> params = new HashMap<>();
        String where = where(new Filter(sellerId, null, List.of(), null), params);
        params.put("unit", unitId);
        return jdbc.sql(SELECT + where + (where.isEmpty() ? " WHERE " : " AND ") + "u.id = :unit")
                .params(params).query(InventoryUnitQueryRepository::unit).optional();
    }

    /** Status changes of a unit, oldest first; staff moves are left out (PO-9). */
    List<HistoryEntry> history(UUID unitId) {
        return jdbc.sql("""
                        SELECT from_status, to_status, cause, occurred_at FROM inventory_unit_history
                        WHERE unit_id = ? AND cause <> 'MOVE'
                        ORDER BY occurred_at, created_at, id""")
                .param(unitId)
                .query((rs, row) -> {
                    String from = rs.getString("from_status");
                    return new HistoryEntry(from == null ? null : UnitStatus.valueOf(from),
                            UnitStatus.valueOf(rs.getString("to_status")),
                            UnitHistoryCause.valueOf(rs.getString("cause")),
                            rs.getTimestamp("occurred_at").toInstant());
                })
                .list();
    }

    private static String where(Filter filter, Map<String, Object> params) {
        List<String> conditions = new ArrayList<>();
        if (filter.sellerId() != null) {
            conditions.add("u.seller_id = :seller");
            params.put("seller", filter.sellerId());
        }
        if (filter.productId() != null) {
            conditions.add("u.product_id = :product");
            params.put("product", filter.productId());
        }
        if (!filter.statuses().isEmpty()) {
            conditions.add("u.status IN (:statuses)");
            params.put("statuses", filter.statuses().stream().map(Enum::name).toList());
        }
        if (filter.barcode() != null) {
            conditions.add("u.barcode = :barcode");
            params.put("barcode", filter.barcode());
        }
        return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
    }

    private static UnitResponse unit(ResultSet rs, int row) throws SQLException {
        return new UnitResponse(rs.getObject("id", UUID.class), rs.getString("barcode"),
                rs.getString("manufacturer_serial"), rs.getObject("product_id", UUID.class), rs.getString("sku"),
                UnitStatus.valueOf(rs.getString("status")), rs.getTimestamp("updated_at").toInstant());
    }
}
