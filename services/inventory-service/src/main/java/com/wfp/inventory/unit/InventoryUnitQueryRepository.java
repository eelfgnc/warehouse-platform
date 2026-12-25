package com.wfp.inventory.unit;

import com.wfp.inventory.common.security.WarehouseScope;
import com.wfp.inventory.unit.dto.StaffUnitDetailResponse;
import com.wfp.inventory.unit.dto.StaffUnitResponse;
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
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Reads of serialized units. The seller statements select no warehouse, location, reservation or actor column
 * (ADR-0017 C). A page is one query plus one count, whatever its size.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class InventoryUnitQueryRepository {

    /** Null (or empty statuses) means "not filtered"; the scope is always applied. */
    record Filter(UUID sellerId, UUID productId, List<UnitStatus> statuses, String barcode, UUID warehouseId,
                  UUID locationId, WarehouseScope scope) {

        /** The filter of the seller views, which know no warehouses. */
        Filter(UUID sellerId, UUID productId, List<UnitStatus> statuses, String barcode) {
            this(sellerId, productId, statuses, barcode, null, null, WarehouseScope.UNRESTRICTED);
        }
    }

    /** A statement with its parameters. */
    record Query(String sql, Map<String, Object> params) {
    }

    // left join: a unit is shown even while the product read model has no row for it
    private static final String SELECT = """
            SELECT u.id, u.barcode, u.manufacturer_serial, u.product_id, p.sku, u.status, u.updated_at
            FROM inventory_unit u
            LEFT JOIN product_summary p ON p.product_id = u.product_id""";

    // left joins: see above, and a unit may have no location, or one the read model does not know yet
    private static final String STAFF_SELECT = """
            SELECT u.id, u.barcode, u.manufacturer_serial, u.product_id, p.sku, u.status, u.updated_at, u.seller_id,
                   u.warehouse_id, u.location_id, l.code AS location_code, u.current_reservation_id,
                   u.quarantine_lot_id
            FROM inventory_unit u
            LEFT JOIN product_summary p ON p.product_id = u.product_id
            LEFT JOIN location_summary l ON l.location_id = u.location_id""";

    private final JdbcClient jdbc;

    /** @param orderBy built from the sort whitelist of the service, never from the request text */
    Page<UnitResponse> search(Filter filter, String orderBy, int page, int size) {
        return search(SELECT, filter, orderBy, page, size, InventoryUnitQueryRepository::unit);
    }

    Page<StaffUnitResponse> searchForStaff(Filter filter, String orderBy, int page, int size) {
        return search(STAFF_SELECT, filter, orderBy, page, size, (rs, row) -> {
            UnitResponse unit = unit(rs, row);
            return new StaffUnitResponse(unit.unitId(), unit.barcode(), unit.manufacturerSerial(), unit.productId(),
                    unit.sku(), uuid(rs, "seller_id"), unit.status(), uuid(rs, "warehouse_id"),
                    uuid(rs, "location_id"), rs.getString("location_code"), unit.updatedAt());
        });
    }

    private <T> Page<T> search(String select, Filter filter, String orderBy, int page, int size,
                               RowMapper<T> mapper) {
        var pageable = PageRequest.of(page, size);
        if (filter.scope().isNone()) {
            return new PageImpl<>(List.of(), pageable, 0);
        }
        Map<String, Object> params = new HashMap<>();
        String where = where(filter, params);
        long total = jdbc.sql("SELECT count(*) FROM inventory_unit u" + where)
                .params(params).query(Long.class).single();
        Query query = page(select, filter, orderBy, page, size);
        List<T> content = jdbc.sql(query.sql()).params(query.params()).query(mapper).list();
        return new PageImpl<>(content, pageable, total);
    }

    /** The statement of one seller page, apart so that a test can look at its plan. */
    static Query page(Filter filter, String orderBy, int page, int size) {
        return page(SELECT, filter, orderBy, page, size);
    }

    /** The same for staff. The scope must not be empty. */
    static Query staffPage(Filter filter, String orderBy, int page, int size) {
        return page(STAFF_SELECT, filter, orderBy, page, size);
    }

    private static Query page(String select, Filter filter, String orderBy, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        String where = where(filter, params);
        params.put("size", size);
        params.put("offset", Math.multiplyExact(page, size));
        return new Query(select + where + " ORDER BY " + orderBy + " LIMIT :size OFFSET :offset", params);
    }

    /** @param sellerId null for an admin, who may read every seller's unit */
    Optional<UnitResponse> find(UUID sellerId, UUID unitId) {
        Map<String, Object> params = new HashMap<>();
        String where = where(new Filter(sellerId, null, List.of(), null), params);
        params.put("unit", unitId);
        return jdbc.sql(SELECT + where + (where.isEmpty() ? " WHERE " : " AND ") + "u.id = :unit")
                .params(params).query(InventoryUnitQueryRepository::unit).optional();
    }

    /** The unit with its full history; empty for an unknown unit and one outside the scope. */
    Optional<StaffUnitDetailResponse> findForStaff(WarehouseScope scope, UUID unitId) {
        if (scope.isNone()) {
            return Optional.empty();
        }
        Map<String, Object> params = new HashMap<>();
        String where = where(new Filter(null, null, List.of(), null, null, null, scope), params);
        params.put("unit", unitId);
        return jdbc.sql(STAFF_SELECT + where + (where.isEmpty() ? " WHERE " : " AND ") + "u.id = :unit")
                .params(params)
                .query((rs, row) -> {
                    UnitResponse unit = unit(rs, row);
                    return new StaffUnitDetailResponse(unit.unitId(), unit.barcode(), unit.manufacturerSerial(),
                            unit.productId(), unit.sku(), uuid(rs, "seller_id"), unit.status(),
                            uuid(rs, "warehouse_id"), uuid(rs, "location_id"), rs.getString("location_code"),
                            unit.updatedAt(), uuid(rs, "current_reservation_id"), uuid(rs, "quarantine_lot_id"),
                            staffHistory(unitId));
                })
                .optional();
    }

    private List<StaffUnitDetailResponse.HistoryEntry> staffHistory(UUID unitId) {
        return jdbc.sql("""
                        SELECT h.from_status, h.to_status, h.cause, h.cause_id, h.occurred_at, h.warehouse_id,
                               h.location_id, l.code AS location_code, h.created_by
                        FROM inventory_unit_history h
                        LEFT JOIN location_summary l ON l.location_id = h.location_id
                        WHERE h.unit_id = ?
                        ORDER BY h.occurred_at, h.created_at, h.id""")
                .param(unitId)
                .query((rs, row) -> {
                    String from = rs.getString("from_status");
                    return new StaffUnitDetailResponse.HistoryEntry(from == null ? null : UnitStatus.valueOf(from),
                            UnitStatus.valueOf(rs.getString("to_status")),
                            StaffUnitHistoryCause.valueOf(rs.getString("cause")), uuid(rs, "cause_id"),
                            rs.getTimestamp("occurred_at").toInstant(), uuid(rs, "warehouse_id"),
                            uuid(rs, "location_id"), rs.getString("location_code"), uuid(rs, "created_by"));
                })
                .list();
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
        if (!filter.scope().isUnrestricted()) {
            conditions.add("u.warehouse_id IN (:scope)");
            params.put("scope", filter.scope().warehouseIds());
        }
        if (filter.warehouseId() != null) {
            conditions.add("u.warehouse_id = :warehouse");
            params.put("warehouse", filter.warehouseId());
        }
        if (filter.locationId() != null) {
            conditions.add("u.location_id = :location");
            params.put("location", filter.locationId());
        }
        return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
    }

    private static UnitResponse unit(ResultSet rs, int row) throws SQLException {
        return new UnitResponse(rs.getObject("id", UUID.class), rs.getString("barcode"),
                rs.getString("manufacturer_serial"), rs.getObject("product_id", UUID.class), rs.getString("sku"),
                UnitStatus.valueOf(rs.getString("status")), rs.getTimestamp("updated_at").toInstant());
    }

    private static UUID uuid(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, UUID.class);
    }
}
