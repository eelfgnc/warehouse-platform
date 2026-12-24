package com.wfp.inventory.reservation;

import com.wfp.inventory.support.IntegrationTestBase;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Stock fixtures and order events for the reservation tests. Every test has its own seller. */
abstract class ReservationTestBase extends IntegrationTestBase {

    static final String CREATED = "fulfillment.FulfillmentOrderCreated.v1";
    static final String RETRIED = "fulfillment.FulfillmentOrderReservationRetried.v1";

    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    final UUID seller = UUID.randomUUID();

    record Line(UUID productId, int quantity) {
    }

    static Line line(UUID productId, int quantity) {
        return new Line(productId, quantity);
    }

    UUID product() {
        return product(UUID.randomUUID(), "QUANTITY");
    }

    UUID product(UUID id, String trackingMode) {
        jdbc.sql("""
                        INSERT INTO product_summary (product_id, seller_id, sku, name, tracking_mode, active,
                                                     tracking_mode_locked, source_version)
                        VALUES (?, ?, 'SKU-1', 'Mug', ?, true, true, 1)""")
                .params(id, seller, trackingMode).update();
        jdbc.sql("INSERT INTO product_stock (product_id, seller_id) VALUES (?, ?)").params(id, seller).update();
        return id;
    }

    UUID warehouse(String code, String country) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO warehouse_summary (warehouse_id, code, name, country, active, source_version)
                        VALUES (?, ?, 'Warehouse', ?, true, 1)""")
                .params(id, code, country).update();
        return id;
    }

    UUID location(UUID warehouseId, String code) {
        return location(warehouseId, code, "STORAGE");
    }

    UUID location(UUID warehouseId, String code, String type) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO location_summary (location_id, warehouse_id, code, type, active, source_version)
                        VALUES (?, ?, ?, ?, true, 1)""")
                .params(id, warehouseId, code, type).update();
        return id;
    }

    /** Sellable stock at a location, with its units if the product is serialized. */
    UUID stock(UUID productId, UUID locationId, int quantity) {
        UUID warehouseId = jdbc.sql("SELECT warehouse_id FROM location_summary WHERE location_id = ?")
                .param(locationId).query(UUID.class).single();
        String mode = jdbc.sql("SELECT tracking_mode FROM product_summary WHERE product_id = ?")
                .param(productId).query(String.class).single();
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO stock_item (id, seller_id, product_id, tracking_mode, warehouse_id, location_id,
                                                on_hand)
                        VALUES (?, ?, ?, ?, ?, ?, ?)""")
                .params(id, seller, productId, mode, warehouseId, locationId, quantity).update();
        jdbc.sql("UPDATE product_stock SET on_hand = on_hand + ? WHERE product_id = ?")
                .params(quantity, productId).update();
        for (int i = 0; i < quantity && mode.equals("SERIALIZED"); i++) {
            jdbc.sql("""
                            INSERT INTO inventory_unit (id, barcode, manufacturer_serial, seller_id, product_id,
                                                        warehouse_id, location_id, status, source_shipment_id)
                            VALUES (?, ?, ?, ?, ?, ?, ?, 'AVAILABLE', ?)""")
                    .params(UUID.randomUUID(),
                            "IU%010d".formatted(ThreadLocalRandom.current().nextLong(10_000_000_000L)),
                            "SN-" + i, seller, productId, warehouseId, locationId, UUID.randomUUID())
                    .update();
        }
        return id;
    }

    /** The payload exactly as fulfillment-service builds it ({@code OrderEvents.created}). */
    String orderData(UUID orderId, String country, Line... lines) {
        List<String> entries = new ArrayList<>();
        for (Line line : lines) {
            entries.add("""
                    {"lineId":"%s","productId":"%s","sku":"SKU-1","trackingMode":"QUANTITY","quantity":%d}"""
                    .formatted(UUID.randomUUID(), line.productId(), line.quantity()));
        }
        return """
                {"orderId":"%s","orderNumber":"FO-00000001","sellerId":"%s","orderType":"STANDARD",
                 "externalOrderReference":"113-1","salesChannel":"Etsy","lines":[%s],"recipientCountry":"%s",
                 "createdAt":"2026-12-24T10:00:00.000Z"}""".formatted(orderId, seller, String.join(",", entries), country);
    }

    static String retryData(String orderData, int attempt) {
        return orderData.substring(0, orderData.length() - 1) + ",\"attempt\":" + attempt
                + ",\"retriedByUserId\":\"" + UUID.randomUUID() + "\",\"retriedAt\":\"2026-12-24T11:00:00.000Z\"}";
    }

    String envelope(UUID eventId, String type, UUID orderId, String data) {
        return """
                {"specversion":"1.0","id":"%s","source":"/fulfillment-service","type":"%s","subject":"%s",
                 "time":"2026-12-24T10:00:00.000Z","datacontenttype":"application/json","sellerid":"%s","data":%s}
                """.formatted(eventId, type, orderId, seller, data);
    }

    Map<String, Object> total(UUID productId) {
        return jdbc.sql("SELECT on_hand, reserved, available FROM product_stock WHERE product_id = ?")
                .param(productId).query().singleRow();
    }

    Map<String, Object> item(UUID stockItemId) {
        return jdbc.sql("SELECT on_hand, reserved, available FROM stock_item WHERE id = ?")
                .param(stockItemId).query().singleRow();
    }

    List<Map<String, Object>> reservations(UUID orderId) {
        return jdbc.sql("SELECT * FROM reservation WHERE fulfillment_order_id = ?").param(orderId).query().listOfRows();
    }

    List<Map<String, Object>> attempts(UUID orderId) {
        return jdbc.sql("SELECT * FROM reservation_attempt WHERE fulfillment_order_id = ? ORDER BY attempt_no")
                .param(orderId).query().listOfRows();
    }

    /** The outbox envelopes about the order on the topic, oldest first. */
    List<JsonNode> published(String topic, UUID orderId) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE topic = ? AND message_key = ? ORDER BY seq")
                .params(topic, orderId.toString()).query(String.class).list().stream()
                .map(json::readTree).collect(Collectors.toList());
    }

    List<JsonNode> results(UUID orderId) {
        return published("inventory.reservation.events", orderId);
    }

    /** Totals equal the sum of the items, and reserved equals the allocations of active reservations. */
    void assertConsistent(UUID productId) {
        org.assertj.core.api.Assertions.assertThat(jdbc.sql("""
                        SELECT count(*) FROM product_stock p WHERE p.product_id = :id AND (
                            p.on_hand <> (SELECT coalesce(sum(on_hand), 0) FROM stock_item WHERE product_id = :id)
                            OR p.reserved <> (SELECT coalesce(sum(reserved), 0) FROM stock_item WHERE product_id = :id)
                            OR p.reserved <> (SELECT coalesce(sum(a.quantity), 0) FROM reservation_allocation a
                                JOIN reservation r ON r.id = a.reservation_id
                                WHERE a.product_id = :id AND r.status = 'ACTIVE'))""")
                .param("id", productId).query(Long.class).single()).isZero();
    }
}
