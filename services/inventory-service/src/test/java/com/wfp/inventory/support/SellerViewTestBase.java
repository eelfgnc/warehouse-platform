package com.wfp.inventory.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Rows and requests for the tests of the seller views. Every test has its own seller. */
public abstract class SellerViewTestBase extends IntegrationTestBase {

    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcClient jdbc;
    @Autowired protected JsonMapper json;

    protected final UUID seller = UUID.randomUUID();

    protected UUID product(UUID sellerId, String sku, String name, String trackingMode, boolean active) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO product_summary (product_id, seller_id, sku, name, tracking_mode, active,
                                                     tracking_mode_locked, source_version)
                        VALUES (?, ?, ?, ?, ?, ?, true, 1)""")
                .params(id, sellerId, sku, name, trackingMode, active).update();
        return id;
    }

    protected UUID product(String sku) {
        return product(seller, sku, "Mug", "QUANTITY", true);
    }

    /** The totals row, as if inventory had first known the product at {@code createdAt}. */
    protected void totals(UUID productId, UUID sellerId, int onHand, int reserved, int quarantined, String createdAt) {
        jdbc.sql("""
                        INSERT INTO product_stock (product_id, seller_id, on_hand, reserved, quarantined, created_at)
                        VALUES (?, ?, ?, ?, ?, ?::timestamptz)""")
                .params(productId, sellerId, onHand, reserved, quarantined, createdAt).update();
    }

    protected void threshold(UUID productId, UUID sellerId, int threshold, String state) {
        jdbc.sql("""
                        INSERT INTO low_stock_threshold (id, seller_id, product_id, threshold, alert_state)
                        VALUES (?, ?, ?, ?, ?)""")
                .params(UUID.randomUUID(), sellerId, productId, threshold, state).update();
    }

    /** A {@code DAMAGED} adjustment of 2 with its stock item, for a lot whose rows a test writes itself. */
    protected void damagedAdjustment(UUID id, UUID sellerId, UUID productId, UUID warehouseId, UUID lotId,
                                     String createdAt) {
        jdbc.sql("INSERT INTO product_stock (product_id, seller_id) VALUES (?, ?) ON CONFLICT DO NOTHING")
                .params(productId, sellerId).update();
        UUID location = UUID.randomUUID();
        UUID item = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO stock_item (id, seller_id, product_id, tracking_mode, warehouse_id, location_id)
                        VALUES (?, ?, ?, 'QUANTITY', ?, ?)""")
                .params(item, sellerId, productId, warehouseId, location).update();
        jdbc.sql("""
                        INSERT INTO stock_adjustment (id, seller_id, product_id, sku, tracking_mode, warehouse_id,
                            location_id, stock_item_id, quantity_delta, reason_code, damage_reason_code, note,
                            seller_note, quarantine_lot_id, quarantine_location_id, adjusted_at, created_at,
                            created_by)
                        VALUES (?, ?, ?, 'MUG', 'QUANTITY', ?, ?, ?, -2, 'DAMAGED', 'DEFECTIVE', 'Staff only',
                            'Arrived broken', ?, ?, ?::timestamptz, ?::timestamptz, ?)""")
                .params(id, sellerId, productId, warehouseId, location, item, lotId, UUID.randomUUID(), createdAt,
                        createdAt, UUID.randomUUID())
                .update();
    }

    protected static String barcode() {
        return "IU%010d".formatted(ThreadLocalRandom.current().nextLong(10_000_000_000L));
    }

    protected UUID unit(UUID sellerId, UUID productId, String barcode, String status, String createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO inventory_unit (id, barcode, manufacturer_serial, seller_id, product_id,
                                                    warehouse_id, location_id, status, source_shipment_id,
                                                    created_at, updated_at)
                        VALUES (?, ?, 'SN-1', ?, ?, ?, ?, ?, ?, ?::timestamptz, ?::timestamptz)""")
                .params(id, barcode, sellerId, productId, UUID.randomUUID(), UUID.randomUUID(), status,
                        UUID.randomUUID(), createdAt, createdAt)
                .update();
        return id;
    }

    protected void history(UUID unitId, String from, String to, String cause, String occurredAt) {
        jdbc.sql("""
                        INSERT INTO inventory_unit_history (id, unit_id, seller_id, from_status, to_status,
                                                            warehouse_id, location_id, cause, cause_id, occurred_at,
                                                            created_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::timestamptz, ?)""")
                .params(UUID.randomUUID(), unitId, seller, from, to, UUID.randomUUID(), UUID.randomUUID(), cause,
                        UUID.randomUUID(), Instant.parse(occurredAt).toString(), UUID.randomUUID())
                .update();
    }

    protected String sellerToken() {
        return token(List.of("SELLER"), seller);
    }

    protected static String token(List<String> roles, UUID sellerId) {
        return "Bearer " + TestTokens.token(UUID.randomUUID().toString(), roles,
                sellerId == null ? null : sellerId.toString(), null);
    }

    protected ResultActions call(String authorization, String uri, Object... variables) throws Exception {
        return mvc.perform(get(uri, variables).header("Authorization", authorization));
    }

    /** The body of a {@code 200} answer. */
    protected JsonNode body(String authorization, String uri, Object... variables) throws Exception {
        var response = call(authorization, uri, variables).andReturn().getResponse();
        if (response.getStatus() != 200) {
            throw new AssertionError(response.getStatus() + " " + response.getContentAsString());
        }
        return json.readTree(response.getContentAsString());
    }

    protected static List<String> values(JsonNode page, String field) {
        return page.path("content").valueStream().map(row -> row.path(field).asString()).toList();
    }
}
