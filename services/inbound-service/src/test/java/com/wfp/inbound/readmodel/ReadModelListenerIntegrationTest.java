package com.wfp.inbound.readmodel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.wfp.inbound.support.IntegrationTestBase;
import com.wfp.inbound.support.KafkaTestSupport;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;

/** UC-INBOUND-011, through Kafka. The event types are copied from architecture/services/events.md. */
class ReadModelListenerIntegrationTest extends IntegrationTestBase {

    private static final String PRODUCTS = "catalog.product.events";
    private static final String WAREHOUSES = "warehouse.warehouse.events";
    private static final String LOCATIONS = "warehouse.location.events";

    @Autowired KafkaTemplate<Object, Object> kafka;
    @Autowired JdbcClient jdbc;

    private final UUID id = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();

    @ParameterizedTest
    @ValueSource(strings = {"Created", "Updated", "Deactivated", "Reactivated"})
    void everyProductEventStoresTheSnapshot(String change) {
        send(PRODUCTS, "catalog.Product" + change + ".v1", product("SKU-1", 3, false));

        Map<String, Object> row = row("product_summary", "product_id", 3);
        assertThat(row).containsEntry("seller_id", owner).containsEntry("sku", "SKU-1").containsEntry("name", "Mug")
                .containsEntry("tracking_mode", "SERIALIZED").containsEntry("tracking_mode_locked", true)
                .containsEntry("active", false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Created", "Updated", "Deactivated"})
    void everyWarehouseEventStoresTheSnapshot(String change) {
        send(WAREHOUSES, "warehouse.Warehouse" + change + ".v1", warehouse(2, "\"occurredAt\":\"2026-10-07T14:03:22.123Z\""));

        Map<String, Object> row = row("warehouse_summary", "warehouse_id", 2);
        assertThat(row).containsEntry("code", "WH1").containsEntry("name", "Main").containsEntry("address_line1", "Street 1")
                .containsEntry("address_line2", null).containsEntry("address_city", "Izmir")
                .containsEntry("address_postal_code", "35000").containsEntry("address_region", null)
                .containsEntry("address_country", "TR").containsEntry("time_zone", "Europe/Istanbul")
                .containsEntry("default_for_inbound", true).containsEntry("active", true);
        assertThat(row.get("source_occurred_at")).isEqualTo(java.sql.Timestamp.from(java.time.Instant.parse("2026-10-07T14:03:22.123Z")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Created", "Updated", "Deactivated"})
    void everyLocationEventStoresTheSnapshot(String change) {
        send(LOCATIONS, "warehouse.Location" + change + ".v1", """
                {"locationId":"%s","warehouseId":"%s","code":"A-01","type":"QUARANTINE","active":false,"version":4}
                """.formatted(id, owner));

        assertThat(row("location_summary", "location_id", 4)).containsEntry("warehouse_id", owner)
                .containsEntry("code", "A-01").containsEntry("type", "QUARANTINE").containsEntry("active", false);
    }

    /** Criterion 1, A1: only a newer version changes the row; older and equal ones are marked as processed. */
    @Test
    void onlyANewerVersionChangesTheRow() {
        send(PRODUCTS, "catalog.ProductUpdated.v1", product("SKU-5", 5, true));
        row("product_summary", "product_id", 5);
        UUID older = send(PRODUCTS, "catalog.ProductUpdated.v1", product("SKU-4", 4, true));
        UUID equal = send(PRODUCTS, "catalog.ProductUpdated.v1", product("SKU-X", 5, true));
        await().atMost(Duration.ofSeconds(20)).until(() -> processed(older) + processed(equal) == 2);

        assertThat(row("product_summary", "product_id", 5)).containsEntry("sku", "SKU-5");
        send(PRODUCTS, "catalog.ProductDeactivated.v1", product("SKU-6", 6, false));
        assertThat(row("product_summary", "product_id", 6)).containsEntry("sku", "SKU-6").containsEntry("active", false);
    }

    /** Criterion 2. */
    @Test
    void aDuplicateEventIsProcessedOnce() {
        UUID eventId = UUID.randomUUID();
        send(PRODUCTS, "catalog.ProductCreated.v1", product("SKU-1", 1, true), eventId);
        Object syncedAt = row("product_summary", "product_id", 1).get("synced_at");
        send(PRODUCTS, "catalog.ProductCreated.v1", product("SKU-1", 1, true), eventId);
        UUID last = send(PRODUCTS, "catalog.SomethingNew.v1", "{}"); // E1: an unknown type is ignored
        await().atMost(Duration.ofSeconds(20)).until(() -> processed(last) == 1);

        assertThat(processed(eventId)).isEqualTo(1);
        assertThat(row("product_summary", "product_id", 1)).containsEntry("synced_at", syncedAt);
    }

    /** Criterion 7, E1: a missing version or event time goes to the dead-letter topic; later messages are handled. */
    @Test
    void incompleteEventsAreDeadLettered() {
        try (var products = KafkaTestSupport.consumer(kafkaBootstrapServers(), PRODUCTS + ".dlt");
             var warehouses = KafkaTestSupport.consumer(kafkaBootstrapServers(), WAREHOUSES + ".dlt")) {
            UUID noVersion = send(PRODUCTS, "catalog.ProductCreated.v1",
                    product("SKU-1", 1, true).replace("\"version\":1", "\"other\":1"));
            UUID noTime = send(WAREHOUSES, "warehouse.WarehouseCreated.v1", warehouse(1, "\"other\":1"));

            assertThat(KafkaTestSupport.poll(products, 1, Duration.ofSeconds(20)))
                    .singleElement().satisfies(r -> assertThat(r.value()).contains(noVersion.toString()));
            assertThat(KafkaTestSupport.poll(warehouses, 1, Duration.ofSeconds(20)))
                    .singleElement().satisfies(r -> assertThat(r.value()).contains(noTime.toString()));
            assertThat(processed(noVersion) + processed(noTime)).isZero();
        }
        send(PRODUCTS, "catalog.ProductCreated.v1", product("SKU-1", 1, true));
        row("product_summary", "product_id", 1);
    }

    private String product(String sku, int version, boolean active) {
        return """
                {"productId":"%s","sellerId":"%s","sku":"%s","name":"Mug","barcode":"12345670",
                 "trackingMode":"SERIALIZED","active":%s,"trackingModeLocked":true,"weightGrams":1,"lengthMm":1,
                 "widthMm":1,"heightMm":1,"version":%d,"occurredAt":"2026-10-07T14:03:22.123Z"}
                """.formatted(id, owner, sku, active, version);
    }

    private String warehouse(int version, String lastField) {
        return """
                {"warehouseId":"%s","code":"WH1","name":"Main",
                 "address":{"line1":"Street 1","city":"Izmir","postalCode":"35000","country":"TR"},
                 "timeZone":"Europe/Istanbul","defaultForInbound":true,"active":true,"version":%d,%s}
                """.formatted(id, version, lastField);
    }

    private UUID send(String topic, String type, String data) {
        return send(topic, type, data, UUID.randomUUID());
    }

    private UUID send(String topic, String type, String data, UUID eventId) {
        kafka.send(topic, id.toString(), """
                {"specversion":"1.0","id":"%s","source":"/test","type":"%s","subject":"%s",
                 "time":"2026-10-07T14:03:22.123Z","datacontenttype":"application/json","data":%s}
                """.formatted(eventId, type, id, data)).join();
        return eventId;
    }

    /** Waits until the row of {@link #id} has the version. */
    private Map<String, Object> row(String table, String key, long version) {
        var query = jdbc.sql("SELECT * FROM " + table + " WHERE " + key + " = ? AND source_version = ?")
                .params(id, version);
        await().atMost(Duration.ofSeconds(20)).until(() -> query.query().listOfRows().size() == 1);
        return query.query().singleRow();
    }

    private int processed(UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM processed_event WHERE event_id = ?").param(eventId)
                .query(Integer.class).single();
    }
}
