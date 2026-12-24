package com.wfp.inbound.readmodel;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** What the business code may read of other services' data. */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReadModels {

    public record Product(UUID id, UUID sellerId, String sku, String name, TrackingMode trackingMode, boolean active) {
    }

    public record Warehouse(UUID id, Address address, ZoneId timeZone, boolean active) {
    }

    public record Address(String line1, String line2, String city, String postalCode, String region, String country) {
    }

    /** How staff know a warehouse. */
    public record WarehouseLabel(String code, String name) {
    }

    private static final String WAREHOUSE = """
            SELECT warehouse_id, address_line1, address_line2, address_city, address_postal_code, address_region,
                   address_country, time_zone, active
            FROM warehouse_summary
            """;

    private final JdbcClient jdbc;

    /** The known products of a seller; unknown and foreign ones are left out, so a caller cannot tell them apart. */
    public Map<UUID, Product> products(UUID sellerId, Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("""
                        SELECT product_id, seller_id, sku, name, tracking_mode, active FROM product_summary
                        WHERE seller_id = :seller AND product_id IN (:ids)
                        """)
                .param("seller", sellerId).param("ids", ids)
                .query((rs, n) -> new Product(rs.getObject("product_id", UUID.class),
                        rs.getObject("seller_id", UUID.class), rs.getString("sku"), rs.getString("name"),
                        TrackingMode.valueOf(rs.getString("tracking_mode")), rs.getBoolean("active")))
                .stream().collect(Collectors.toMap(Product::id, Function.identity()));
    }

    /** UC-INBOUND-001 BR-4: the most recently flagged default, because two can exist for a moment. */
    public Optional<Warehouse> receivingWarehouse() {
        return jdbc.sql(WAREHOUSE + """
                        WHERE default_for_inbound AND active ORDER BY source_occurred_at DESC, warehouse_id LIMIT 1
                        """)
                .query(ReadModels::warehouse).optional();
    }

    public Optional<Warehouse> warehouse(UUID id) {
        return jdbc.sql(WAREHOUSE + "WHERE warehouse_id = ?").param(id).query(ReadModels::warehouse).optional();
    }

    public Optional<WarehouseLabel> warehouseLabel(UUID id) {
        return jdbc.sql("SELECT code, name FROM warehouse_summary WHERE warehouse_id = ?").param(id)
                .query((rs, n) -> new WarehouseLabel(rs.getString("code"), rs.getString("name"))).optional();
    }

    /** The current codes, also of inactive locations; unknown ones are left out. */
    public Map<UUID, String> locationCodes(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("SELECT location_id, code FROM location_summary WHERE location_id IN (:ids)")
                .param("ids", ids)
                .query((rs, n) -> Map.entry(rs.getObject("location_id", UUID.class), rs.getString("code")))
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** Which of these locations may take accepted goods of this warehouse. */
    public Set<UUID> storageLocations(Collection<UUID> ids, UUID warehouseId) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        return jdbc.sql("""
                        SELECT location_id FROM location_summary
                        WHERE location_id IN (:ids) AND warehouse_id = :warehouse AND type = 'STORAGE' AND active
                        """)
                .param("ids", ids).param("warehouse", warehouseId)
                .query(UUID.class).set();
    }

    /** Whether rejected goods of this warehouse may go there. */
    public boolean isQuarantineLocation(UUID id, UUID warehouseId) {
        return jdbc.sql("""
                        SELECT count(*) FROM location_summary
                        WHERE location_id = ? AND warehouse_id = ? AND type = 'QUARANTINE' AND active
                        """)
                .params(id, warehouseId).query(Long.class).single() > 0;
    }

    private static Warehouse warehouse(ResultSet rs, int row) throws SQLException {
        var address = new Address(rs.getString("address_line1"), rs.getString("address_line2"),
                rs.getString("address_city"), rs.getString("address_postal_code"), rs.getString("address_region"),
                rs.getString("address_country"));
        return new Warehouse(rs.getObject("warehouse_id", UUID.class), address, ZoneId.of(rs.getString("time_zone")),
                rs.getBoolean("active"));
    }
}
