package com.wfp.inventory.support;

import java.util.List;
import java.util.UUID;

/** Warehouses, locations, stock and requests for the tests of the staff views. */
public abstract class StaffViewTestBase extends SellerViewTestBase {

    protected final UUID warehouseA = UUID.randomUUID();
    protected final UUID warehouseB = UUID.randomUUID();

    protected UUID location(UUID warehouseId, String code) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO location_summary (location_id, warehouse_id, code, type, active, source_version)
                        VALUES (?, ?, ?, 'STORAGE', true, 1)""")
                .params(id, warehouseId, code).update();
        return id;
    }

    /** A stock item with its totals row, which is created on the first item of a product. */
    protected UUID stockItem(UUID productId, UUID warehouseId, UUID locationId, int onHand, int reserved,
                             String createdAt) {
        jdbc.sql("INSERT INTO product_stock (product_id, seller_id) VALUES (?, ?) ON CONFLICT DO NOTHING")
                .params(productId, seller).update();
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO stock_item (id, seller_id, product_id, tracking_mode, warehouse_id, location_id,
                                                on_hand, reserved, created_at)
                        VALUES (?, ?, ?, 'QUANTITY', ?, ?, ?, ?, ?::timestamptz)""")
                .params(id, seller, productId, warehouseId, locationId, onHand, reserved, createdAt).update();
        return id;
    }

    /** A unit at a location, or without one for {@code null}. Statuses that need a lot or reservation get none. */
    protected UUID unitAt(UUID productId, UUID warehouseId, UUID locationId, String barcode, String status,
                          String createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO inventory_unit (id, barcode, seller_id, product_id, warehouse_id, location_id,
                                                    status, source_shipment_id, created_at, updated_at)
                        VALUES (:id, :barcode, :seller, :product, :warehouse, :location, :status, :shipment,
                                :at::timestamptz, :at::timestamptz)""")
                .param("id", id).param("barcode", barcode).param("seller", seller).param("product", productId)
                .param("warehouse", warehouseId).param("location", locationId, java.sql.Types.OTHER)
                .param("status", status).param("shipment", UUID.randomUUID()).param("at", createdAt)
                .update();
        return id;
    }

    protected static String staff(String role, UUID... warehouses) {
        return "Bearer " + TestTokens.token(UUID.randomUUID().toString(), List.of(role), null,
                java.util.Arrays.stream(warehouses).map(UUID::toString).toList());
    }

    protected static String admin() {
        return token(List.of("ADMIN"), null);
    }
}
