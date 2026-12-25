package com.wfp.inventory.stock;

import com.wfp.inventory.common.util.Ids;
import java.sql.Timestamp;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Stock counters, units and ledger. Every writer of a product's stock must first call {@link #lockProducts} in its
 * transaction (data model 3.3). {@code created_by} and {@code updated_by} stay {@code NULL}: system actions.
 */
@Repository
@RequiredArgsConstructor
public class StockRepository {

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    Optional<UUID> warehouseOfLocation(UUID locationId) {
        return jdbc.sql("SELECT warehouse_id FROM location_summary WHERE location_id = ?")
                .param(locationId).query(UUID.class).optional();
    }

    Optional<UUID> sellerOfProduct(UUID productId) {
        return jdbc.sql("SELECT seller_id FROM product_summary WHERE product_id = ?")
                .param(productId).query(UUID.class).optional();
    }

    /**
     * Creates missing totals rows with zeros and locks all of them in ascending product ID order. It also announces
     * {@link ProductStockLocked}, so that low stock is detected before the commit: a new writer of stock needs nothing
     * else for that.
     */
    public void lockProducts(Collection<UUID> productIds, UUID sellerId) {
        var ordered = lockTotals(productIds, sellerId);
        events.publishEvent(new ProductStockLocked(ordered,
                Objects.requireNonNullElse(MDC.getCopyOfContextMap(), Map.of())));
    }

    /**
     * As {@link #lockProducts}, for a writer that changes neither a product total nor a threshold, such as a stock move
     * (UC-INVENTORY-021 BR-1): the lock serializes it with all other writers, but low stock is not evaluated.
     */
    public void lockProductForMove(UUID productId, UUID sellerId) {
        lockTotals(List.of(productId), sellerId);
    }

    private List<UUID> lockTotals(Collection<UUID> productIds, UUID sellerId) {
        // UUID.compareTo is signed and differs from the order of PostgreSQL; the text form does not
        var ordered = productIds.stream().distinct().sorted(Comparator.comparing(UUID::toString)).toList();
        for (UUID productId : ordered) {
            jdbc.sql("""
                            INSERT INTO product_stock (product_id, seller_id) VALUES (?, ?)
                            ON CONFLICT (product_id) DO NOTHING
                            """)
                    .params(productId, sellerId)
                    .update();
        }
        jdbc.sql("""
                        SELECT product_id FROM product_stock WHERE product_id IN (:ids)
                        ORDER BY product_id FOR UPDATE
                        """)
                .param("ids", ordered)
                .query(UUID.class)
                .list();
        return ordered;
    }

    /**
     * Adds the quantity to the stock item of the location and product, creating it if needed.
     *
     * @return the stock item ID, or empty if the existing item has another tracking mode (nothing changed)
     */
    Optional<UUID> addToStockItem(PutAwayRecorded event, PutAwayRecorded.Item item) {
        return jdbc.sql("""
                        INSERT INTO stock_item AS s (id, seller_id, product_id, tracking_mode, warehouse_id,
                                                     location_id, on_hand, last_movement_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, now())
                        ON CONFLICT (location_id, product_id) DO UPDATE SET
                            on_hand = s.on_hand + EXCLUDED.on_hand, last_movement_at = now(), updated_at = now(),
                            updated_by = NULL, version = s.version + 1
                        WHERE s.tracking_mode = EXCLUDED.tracking_mode
                        RETURNING id
                        """)
                .params(Ids.newId(), event.sellerId(), item.productId(), item.trackingMode().name(),
                        event.warehouseId(), item.locationId(), item.quantity())
                .query(UUID.class)
                .optional();
    }

    void addToProductStock(UUID productId, int quantity) {
        jdbc.sql("""
                        UPDATE product_stock SET on_hand = on_hand + ?, updated_at = now(), updated_by = NULL,
                            version = version + 1
                        WHERE product_id = ?
                        """)
                .params(quantity, productId)
                .update();
    }

    /**
     * Inserts an {@code AVAILABLE} unit with its first history entry.
     *
     * @return false if a unit with this ID or barcode exists already (nothing inserted)
     */
    boolean insertUnit(PutAwayRecorded event, PutAwayRecorded.Item item, PutAwayRecorded.Unit unit) {
        int inserted = jdbc.sql("""
                        INSERT INTO inventory_unit (id, barcode, manufacturer_serial, seller_id, product_id,
                                                    warehouse_id, location_id, status, source_shipment_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 'AVAILABLE', ?)
                        ON CONFLICT DO NOTHING
                        """)
                .params(unit.unitId(), unit.barcode(), unit.manufacturerSerial(), event.sellerId(), item.productId(),
                        event.warehouseId(), item.locationId(), event.shipmentId())
                .update();
        if (inserted == 0) {
            return false;
        }
        jdbc.sql("""
                        INSERT INTO inventory_unit_history (id, unit_id, seller_id, to_status, warehouse_id,
                                                            location_id, cause, cause_id, occurred_at)
                        VALUES (?, ?, ?, 'AVAILABLE', ?, ?, 'PUT_AWAY', ?, ?)
                        """)
                .params(Ids.newId(), unit.unitId(), event.sellerId(), event.warehouseId(), item.locationId(),
                        event.shipmentId(), Timestamp.from(event.recordedAt()))
                .update();
        return true;
    }

    void insertPutAwayMovement(PutAwayRecorded event, PutAwayRecorded.Item item, UUID stockItemId) {
        jdbc.sql("""
                        INSERT INTO stock_movement (id, seller_id, product_id, warehouse_id, location_id,
                                                    stock_item_id, movement_type, on_hand_delta, source_type,
                                                    source_id, occurred_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'PUT_AWAY', ?, 'INBOUND_SHIPMENT', ?, ?)
                        """)
                .params(Ids.newId(), event.sellerId(), item.productId(), event.warehouseId(), item.locationId(),
                        stockItemId, item.quantity(), event.shipmentId(), Timestamp.from(event.recordedAt()))
                .update();
    }
}
