package com.wfp.inventory.stock;

import com.wfp.inventory.common.util.Ids;
import com.wfp.inventory.readmodel.LocationType;
import com.wfp.inventory.readmodel.TrackingMode;
import com.wfp.inventory.unit.UnitStatus;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * What a staff action that changes stock (adjustment, move) looks up and locks. Lock order (data model 3.3): the
 * product's stock row ({@link StockRepository}), then stock items in ascending ID order, then units in ascending ID
 * order. The row methods are for callers that hold the product lock.
 */
@Repository
@RequiredArgsConstructor
public class StockRowRepository {

    public record Product(UUID sellerId, String sku, TrackingMode trackingMode) {
    }

    public record Location(UUID warehouseId, String code, LocationType type, boolean active) {
    }

    public record Item(UUID id, int onHand, int reserved) {
    }

    public record Unit(UUID id, String barcode, String manufacturerSerial, UnitStatus status, UUID warehouseId,
                       UUID locationId) {
    }

    private record LocatedItem(UUID locationId, Item item) {
    }

    private final JdbcClient jdbc;

    public Optional<Product> product(UUID productId) {
        return jdbc.sql("SELECT seller_id, sku, tracking_mode FROM product_summary WHERE product_id = ?")
                .param(productId)
                .query((rs, row) -> new Product(rs.getObject("seller_id", UUID.class), rs.getString("sku"),
                        TrackingMode.valueOf(rs.getString("tracking_mode"))))
                .optional();
    }

    public Optional<Location> location(UUID locationId) {
        return jdbc.sql("SELECT warehouse_id, code, type, active FROM location_summary WHERE location_id = ?")
                .param(locationId)
                .query((rs, row) -> new Location(rs.getObject("warehouse_id", UUID.class), rs.getString("code"),
                        LocationType.valueOf(rs.getString("type")), rs.getBoolean("active")))
                .optional();
    }

    public Optional<Item> lockItem(UUID locationId, UUID productId) {
        return Optional.ofNullable(lockItems(productId, List.of(locationId)).get(locationId));
    }

    /**
     * The stock items of the product at these locations, locked in ascending ID order.
     *
     * @return by location ID; a location without a stock item has no entry
     */
    public Map<UUID, Item> lockItems(UUID productId, List<UUID> locationIds) {
        return jdbc.sql("""
                        SELECT id, location_id, on_hand, reserved FROM stock_item
                        WHERE product_id = :product AND location_id IN (:locations)
                        ORDER BY id FOR UPDATE""")
                .param("product", productId)
                .param("locations", locationIds)
                .query((rs, row) -> new LocatedItem(rs.getObject("location_id", UUID.class),
                        new Item(rs.getObject("id", UUID.class), rs.getInt("on_hand"), rs.getInt("reserved"))))
                .list().stream()
                .collect(Collectors.toMap(LocatedItem::locationId, LocatedItem::item));
    }

    /** A new stock item with zero counters. Every creator holds the product lock, so there is no race. */
    public Item createItem(UUID sellerId, UUID productId, TrackingMode mode, UUID warehouseId, UUID locationId,
                           UUID user) {
        UUID id = Ids.newId();
        jdbc.sql("""
                        INSERT INTO stock_item (id, seller_id, product_id, tracking_mode, warehouse_id, location_id,
                                                created_by, updated_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, sellerId, productId, mode.name(), warehouseId, locationId, user, user)
                .update();
        return new Item(id, 0, 0);
    }

    /** The units of the product with these barcodes, locked in ascending ID order. */
    public List<Unit> lockUnits(UUID productId, List<String> barcodes) {
        return jdbc.sql("""
                        SELECT id, barcode, manufacturer_serial, status, warehouse_id, location_id FROM inventory_unit
                        WHERE product_id = :product AND barcode = ANY(:barcodes) ORDER BY id FOR UPDATE""")
                .param("product", productId)
                .param("barcodes", barcodes.toArray(String[]::new))
                .query((rs, row) -> new Unit(rs.getObject("id", UUID.class), rs.getString("barcode"),
                        rs.getString("manufacturer_serial"), UnitStatus.valueOf(rs.getString("status")),
                        rs.getObject("warehouse_id", UUID.class), rs.getObject("location_id", UUID.class)))
                .list();
    }

    /** The barcode lookup by name, for checks of each requested one. */
    public static Map<String, Unit> byBarcode(List<Unit> units) {
        return units.stream().collect(Collectors.toMap(Unit::barcode, Function.identity()));
    }
}
