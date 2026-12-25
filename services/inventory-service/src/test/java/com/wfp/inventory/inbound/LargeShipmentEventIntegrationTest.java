package com.wfp.inventory.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.wfp.inventory.support.IntegrationTestBase;
import com.wfp.inventory.support.KafkaTestSupport;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * The largest shipment events that inbound-service's limits allow (TL-12: 5,000 serialized units, 100 lines) are
 * consumed, and dead-lettered if they cannot be applied: all of it is above Kafka's default message limit of 1 MB.
 */
class LargeShipmentEventIntegrationTest extends IntegrationTestBase {

    private static final String TOPIC = "inbound.inbound-shipment.events";
    /** A control character is 6 bytes in JSON, the most one character of a serial or note can take. */
    private static final String CONTROL = "\\u0001";
    private static final String[] REASONS =
            {"DAMAGED", "DEFECTIVE", "WRONG_ITEM", "EXPIRED", "MISSING_PARTS", "NOT_LABELED", "OTHER"};
    private static final AtomicInteger BARCODES = new AtomicInteger();

    @Autowired KafkaTemplate<Object, Object> kafka;
    @Autowired JdbcClient jdbc;

    private final UUID seller = UUID.randomUUID();
    private final UUID warehouse = UUID.randomUUID();
    private final UUID shipment = UUID.randomUUID();

    @Test
    void theLargestInspectionEventIsDeadLetteredWhenItFailsAndAppliedOtherwise() {
        UUID quarantine = location(warehouse, "QUARANTINE");
        UUID foreign = location(UUID.randomUUID(), "QUARANTINE");
        List<UUID> products = IntStream.range(0, 100).mapToObj(i -> UUID.randomUUID()).toList();
        String lines = IntStream.range(0, 100).mapToObj(i -> rejectedLine(products.get(i), quantity(i)))
                .collect(Collectors.joining(","));

        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            String failing = envelope(UUID.randomUUID(), "inbound.InboundShipmentInspected.v1",
                    inspection(foreign, lines));
            assertThat(failing.getBytes(StandardCharsets.UTF_8).length).isBetween(7_500_000, 10_485_760);
            kafka.send(TOPIC, shipment.toString(), failing).join();

            var deadLetters = new ArrayList<String>();
            await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
                dlt.poll(Duration.ofMillis(200)).forEach(r -> deadLetters.add(r.value()));
                assertThat(deadLetters).contains(failing);
            });
        }

        UUID eventId = send("inbound.InboundShipmentInspected.v1", inspection(quarantine, lines));
        processed(eventId);

        assertThat(count("SELECT count(*) FROM inventory_unit WHERE seller_id = ? AND status = 'QUARANTINED'"))
                .isEqualTo(5000);
        // the events of the two lots with 2,000 units are above 1 MB as well
        await().atMost(Duration.ofSeconds(60)).until(() -> count("""
                SELECT count(*) FROM outbox_event WHERE topic = 'inventory.quarantine-lot.events'
                    AND payload ->> 'sellerid' = ?::text AND sent_at IS NOT NULL""") == 100);
        assertThat(count("""
                SELECT max(octet_length(payload::text)) FROM outbox_event
                WHERE topic = 'inventory.quarantine-lot.events' AND payload ->> 'sellerid' = ?::text"""))
                .isGreaterThan(1_048_576);
    }

    @Test
    void theLargestPutAwayEventIsApplied() {
        UUID storage = location(warehouse, "STORAGE");
        List<String> items = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            UUID product = product();
            for (int u = 0; u < 50; u++) {
                items.add("""
                        {"productId":"%s","trackingMode":"SERIALIZED","locationId":"%s","quantity":1,"units":[%s]}"""
                        .formatted(product, storage, unit(null)));
            }
        }
        String data = """
                {"shipmentId":"%s","shipmentNumber":"IN-00000001","sellerId":"%s","warehouseId":"%s",
                 "putAwayId":"%s","items":[%s],"recordedByUserId":"%s","recordedAt":"2026-12-01T10:00:00.000Z"}
                """.formatted(shipment, seller, warehouse, UUID.randomUUID(), String.join(",", items),
                UUID.randomUUID());
        assertThat(data.length()).isBetween(4_000_000, 10_485_760);

        processed(send("inbound.InboundPutAwayRecorded.v1", data));

        assertThat(count("SELECT count(*) FROM inventory_unit WHERE seller_id = ? AND status = 'AVAILABLE'"))
                .isEqualTo(5000);
    }

    /** 5,000 units over 100 lines, two of them with the most a line can hold. */
    private static int quantity(int line) {
        return line < 2 ? 2000 : line < 22 ? 11 : 10;
    }

    private String rejectedLine(UUID product, int quantity) {
        List<String> units = new ArrayList<>();
        List<String> reasons = new ArrayList<>();
        for (int r = 0; r < REASONS.length; r++) {
            int share = quantity / REASONS.length + (r < quantity % REASONS.length ? 1 : 0);
            reasons.add("{\"reasonCode\":\"" + REASONS[r] + "\",\"quantity\":" + share + ",\"note\":\""
                    + CONTROL.repeat(1000) + "\"}");
            for (int i = 0; i < share; i++) {
                units.add(unit(REASONS[r]));
            }
        }
        return """
                {"lineId":"%s","productId":"%s","sku":"SKU","trackingMode":"SERIALIZED","acceptedQuantity":0,
                 "rejectedQuantity":%d,"rejectedUnits":[%s],"rejections":[%s],"attachmentIds":[]}"""
                .formatted(UUID.randomUUID(), product, quantity, String.join(",", units), String.join(",", reasons));
    }

    private static String unit(String reason) {
        return "{\"unitId\":\"%s\",\"barcode\":\"IU9%09d\",\"manufacturerSerial\":\"%s\"%s}".formatted(
                UUID.randomUUID(), BARCODES.incrementAndGet(), CONTROL.repeat(100),
                reason == null ? "" : ",\"reasonCode\":\"" + reason + "\"");
    }

    private String inspection(UUID location, String lines) {
        return """
                {"shipmentId":"%s","shipmentNumber":"IN-00000001","sellerId":"%s","warehouseId":"%s",
                 "lines":[%s],"quarantineLocationId":"%s","inspectedAt":"2026-12-01T10:00:00.000Z"}"""
                .formatted(shipment, seller, warehouse, lines, location);
    }

    private String envelope(UUID eventId, String type, String data) {
        return """
                {"specversion":"1.0","id":"%s","source":"/inbound-service","type":"%s","subject":"%s",
                 "time":"2026-12-01T10:00:00.000Z","datacontenttype":"application/json","sellerid":"%s","data":%s}
                """.formatted(eventId, type, shipment, seller, data);
    }

    private UUID send(String type, String data) {
        UUID eventId = UUID.randomUUID();
        kafka.send(TOPIC, shipment.toString(), envelope(eventId, type, data)).join();
        return eventId;
    }

    private void processed(UUID eventId) {
        await().atMost(Duration.ofSeconds(120)).until(() -> jdbc
                .sql("SELECT count(*) FROM processed_event WHERE event_id = ?").param(eventId)
                .query(Integer.class).single() == 1);
    }

    private long count(String sql) {
        return jdbc.sql(sql).param(seller).query(Long.class).single();
    }

    private UUID product() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO product_summary (product_id, seller_id, sku, name, tracking_mode, active,
                                                     tracking_mode_locked, source_version)
                        VALUES (?, ?, 'SKU', 'Phone', 'SERIALIZED', true, true, 1)""")
                .params(id, seller).update();
        return id;
    }

    private UUID location(UUID warehouseId, String type) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO location_summary (location_id, warehouse_id, code, type, active, source_version)
                        VALUES (?, ?, 'A-01', ?, true, 1)""")
                .params(id, warehouseId, type).update();
        return id;
    }
}
