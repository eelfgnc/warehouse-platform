package com.wfp.activity.audit;

import com.wfp.activity.audit.dto.AuditEntryResponse;
import com.wfp.activity.audit.dto.SellerAuditEntryResponse;
import com.wfp.activity.common.security.Roles;
import com.wfp.activity.common.security.WarehouseScope;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Reads of {@code audit_entry}: staff (UC-ACTIVITY-003) and sellers (UC-ACTIVITY-002). Only the conditions that are
 * asked for become SQL text, so that PostgreSQL can choose the index of each combination
 * (architecture/database/activity-service.md).
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AuditEntryQueryRepository {

    private static final String SELECT = """
            SELECT id, event_id, event_source, actor_id, actor_roles, seller_id, warehouse_id, action, resource_type,
                resource_id, occurred_at, recorded_at, trace_id, details
            FROM audit_entry""";

    /** The only columns of the seller view: the others are not even read (UC-ACTIVITY-002 BR-3). */
    private static final String SELLER_SELECT = """
            SELECT id, action, resource_type, resource_id, occurred_at, actor_roles
            FROM audit_entry""";

    /** The roles a seller may learn; anything else a producer put into {@code actorRoles} stays hidden. */
    private static final Set<String> SELLER_VISIBLE_ROLES = Set.of(Roles.SELLER, Roles.WAREHOUSE_WORKER,
            Roles.WAREHOUSE_MANAGER, Roles.ADMIN, "SYSTEM");

    private final JdbcClient jdbc;

    /** Filters of the list; {@code null} means "not filtered". {@code from} is inclusive, {@code to} exclusive. */
    record Filter(String actorId, UUID sellerId, UUID warehouseId, String resourceType, String resourceId,
                  String action, Instant occurredFrom, Instant occurredTo) {
    }

    /** Filters of the seller view; {@code null} means "not filtered". */
    record SellerFilter(String resourceType, String resourceId, String action, Instant occurredFrom,
                        Instant occurredTo) {
    }

    /** Newest first unless {@code ascending}; the ID breaks ties in the same direction, as the indexes do. */
    List<AuditEntryResponse> find(Filter filter, WarehouseScope scope, boolean ascending, int limit, long offset) {
        var where = where(filter, scope);
        String direction = ascending ? " ASC" : " DESC";
        return jdbc.sql(SELECT + where.sql() + " ORDER BY occurred_at" + direction + ", id" + direction
                        + " LIMIT :limit OFFSET :offset")
                .params(where.params()).param("limit", limit).param("offset", offset)
                .query((rs, i) -> map(rs)).list();
    }

    long count(Filter filter, WarehouseScope scope) {
        var where = where(filter, scope);
        return jdbc.sql("SELECT count(*) FROM audit_entry" + where.sql()).params(where.params())
                .query(Long.class).single();
    }

    Optional<AuditEntryResponse> findById(UUID id, WarehouseScope scope) {
        var where = where(new Filter(null, null, null, null, null, null, null, null), scope);
        where.add("id = :id", "id", id);
        return jdbc.sql(SELECT + where.sql()).params(where.params()).query((rs, i) -> map(rs)).list()
                .stream().findFirst();
    }

    /** Ordered like {@link #find}, so that {@code ix_audit_entry_seller} delivers the page. */
    List<SellerAuditEntryResponse> findForSeller(UUID sellerId, Set<String> visibleActions, SellerFilter filter,
                                                 boolean ascending, int limit, long offset) {
        var where = sellerWhere(sellerId, visibleActions, filter);
        String direction = ascending ? " ASC" : " DESC";
        return jdbc.sql(SELLER_SELECT + where.sql() + " ORDER BY occurred_at" + direction + ", id" + direction
                        + " LIMIT :limit OFFSET :offset")
                .params(where.params()).param("limit", limit).param("offset", offset)
                .query((rs, i) -> mapForSeller(rs)).list();
    }

    long countForSeller(UUID sellerId, Set<String> visibleActions, SellerFilter filter) {
        var where = sellerWhere(sellerId, visibleActions, filter);
        return jdbc.sql("SELECT count(*) FROM audit_entry" + where.sql()).params(where.params())
                .query(Long.class).single();
    }

    /** Tenant and allowlist are always part of the query; the filters can only narrow it. */
    private static Where sellerWhere(UUID sellerId, Set<String> visibleActions, SellerFilter filter) {
        // a missing tenant must never become "all sellers"
        Objects.requireNonNull(sellerId, "sellerId");
        var where = where(new Filter(null, sellerId, null, filter.resourceType(), filter.resourceId(),
                filter.action(), filter.occurredFrom(), filter.occurredTo()), WarehouseScope.UNRESTRICTED);
        where.add("action = ANY(:visibleActions)", "visibleActions", visibleActions.toArray(String[]::new));
        return where;
    }

    private static Where where(Filter filter, WarehouseScope scope) {
        var where = new Where(new ArrayList<>(), new HashMap<>());
        if (!scope.isUnrestricted()) {
            if (scope.isNone()) {
                // deny by default: not even the entries without a warehouse (UC-ACTIVITY-003 A1)
                where.conditions().add("FALSE");
            } else {
                where.add("(warehouse_id IN (:scope) OR warehouse_id IS NULL)", "scope", scope.warehouseIds());
            }
        }
        where.add("actor_id = :actorId", "actorId", filter.actorId());
        where.add("seller_id = :sellerId", "sellerId", filter.sellerId());
        where.add("warehouse_id = :warehouseId", "warehouseId", filter.warehouseId());
        where.add("resource_type = :resourceType", "resourceType", filter.resourceType());
        where.add("resource_id = :resourceId", "resourceId", filter.resourceId());
        where.add("action = :action", "action", filter.action());
        where.add("occurred_at >= :occurredFrom", "occurredFrom", utc(filter.occurredFrom()));
        where.add("occurred_at < :occurredTo", "occurredTo", utc(filter.occurredTo()));
        return where;
    }

    private record Where(List<String> conditions, Map<String, Object> params) {

        /** Nothing is added for a {@code null} value. */
        void add(String condition, String name, Object value) {
            if (value != null) {
                conditions.add(condition);
                params.put(name, value);
            }
        }

        String sql() {
            return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        }
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static AuditEntryResponse map(ResultSet rs) throws SQLException {
        return new AuditEntryResponse(rs.getObject("id", UUID.class), rs.getObject("event_id", UUID.class),
                rs.getString("event_source"), rs.getString("actor_id"),
                List.of((String[]) rs.getArray("actor_roles").getArray()), rs.getObject("seller_id", UUID.class),
                rs.getObject("warehouse_id", UUID.class), rs.getString("action"), rs.getString("resource_type"),
                rs.getString("resource_id"), instant(rs, "occurred_at"), instant(rs, "recorded_at"),
                rs.getString("trace_id"), rs.getString("details"));
    }

    private static SellerAuditEntryResponse mapForSeller(ResultSet rs) throws SQLException {
        return new SellerAuditEntryResponse(rs.getObject("id", UUID.class), rs.getString("action"),
                rs.getString("resource_type"), rs.getString("resource_id"), instant(rs, "occurred_at"),
                Arrays.stream((String[]) rs.getArray("actor_roles").getArray())
                        .filter(SELLER_VISIBLE_ROLES::contains).toList());
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }
}
