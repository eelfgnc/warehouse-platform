package com.wfp.inventory.readmodel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.wfp.inventory.support.IntegrationTestBase;
import com.wfp.inventory.support.KafkaTestSupport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;

/** UC-INVENTORY-019, through Kafka. The event types are copied from architecture/services/events.md. */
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
        send(PRODUCTS, "catalog.Product" + change + ".v1", product("SKU-1", 3, true));

        assertThat(row("product_summary", "product_id", 3)).containsEntry("seller_id", owner)
                .containsEntry("sku", "SKU-1").containsEntry("name", "Mug")
                .containsEntry("tracking_mode", "SERIALIZED").containsEntry("tracking_mode_locked", true)
                .containsEntry("active", true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Created", "Updated", "Deactivated"})
    void everyWarehouseEventStoresTheSnapshot(String change) {
        send(WAREHOUSES, "warehouse.Warehouse" + change + ".v1", warehouse(2, true));

        assertThat(row("warehouse_summary", "warehouse_id", 2)).containsEntry("code", "WH1")
                .containsEntry("name", "Main").containsEntry("country", "TR").containsEntry("active", true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Created", "Updated", "Deactivated"})
    void everyLocationEventStoresTheSnapshot(String change) {
        send(LOCATIONS, "warehouse.Location" + change + ".v1", location(4, true));

        assertThat(row("location_summary", "location_id", 4)).containsEntry("warehouse_id", owner)
                .containsEntry("code", "A-01").containsEntry("type", "STORAGE").containsEntry("active", true);
    }

    /**
     * UC-INVENTORY-019 criteria 1 and 2, BR-1 to BR-3, the read-model part: deactivation sets the flag that
     * reservation and availability check read, and keeps the row.
     */
    @Test
    void deactivationClearsTheActiveFlagAndKeepsTheRow() {
        send(PRODUCTS, "catalog.ProductCreated.v1", product("SKU-1", 1, true));
        send(WAREHOUSES, "warehouse.WarehouseCreated.v1", warehouse(1, true));
        send(LOCATIONS, "warehouse.LocationCreated.v1", location(1, true));
        send(PRODUCTS, "catalog.ProductDeactivated.v1", product("SKU-1", 2, false));
        send(WAREHOUSES, "warehouse.WarehouseDeactivated.v1", warehouse(2, false));
        send(LOCATIONS, "warehouse.LocationDeactivated.v1", location(2, false));

        assertThat(row("product_summary", "product_id", 2)).containsEntry("active", false);
        assertThat(row("warehouse_summary", "warehouse_id", 2)).containsEntry("active", false);
        assertThat(row("location_summary", "location_id", 2)).containsEntry("active", false);
    }

    /** UC-INVENTORY-019 criterion 3: a new product has a totals row with zeros; existing totals are not reset. */
    @Test
    void productCreatedAddsAZeroStockRow() {
        send(PRODUCTS, "catalog.ProductCreated.v1", product("SKU-1", 1, true));
        row("product_summary", "product_id", 1);

        assertThat(stock()).containsEntry("seller_id", owner).containsEntry("on_hand", 0).containsEntry("reserved", 0)
                .containsEntry("available", 0).containsEntry("quarantined", 0).containsEntry("created_by", null);

        jdbc.sql("UPDATE product_stock SET on_hand = 5 WHERE product_id = ?").param(id).update();
        UUID again = send(PRODUCTS, "catalog.ProductCreated.v1", product("SKU-1", 1, true));
        await().atMost(Duration.ofSeconds(20)).until(() -> processed(again) == 1);
        assertThat(stock()).containsEntry("on_hand", 5);
    }

    @Test
    void otherProductEventsAddNoStockRow() {
        send(PRODUCTS, "catalog.ProductUpdated.v1", product("SKU-1", 1, true));
        row("product_summary", "product_id", 1);

        assertThat(jdbc.sql("SELECT count(*) FROM product_stock WHERE product_id = ?").param(id)
                .query(Long.class).single()).isZero();
    }

    /** UC-INVENTORY-019 criterion 4, A1: only a newer version changes the row; older and equal ones are processed. */
    @Test
    void outOfOrderEventsLeaveTheNewestState() {
        send(PRODUCTS, "catalog.ProductUpdated.v1", product("SKU-5", 5, true));
        send(WAREHOUSES, "warehouse.WarehouseUpdated.v1", warehouse(5, true));
        send(LOCATIONS, "warehouse.LocationUpdated.v1", location(5, true));
        row("product_summary", "product_id", 5);
        row("warehouse_summary", "warehouse_id", 5);
        row("location_summary", "location_id", 5);

        UUID older = send(PRODUCTS, "catalog.ProductDeactivated.v1", product("SKU-4", 4, false));
        UUID equal = send(PRODUCTS, "catalog.ProductUpdated.v1", product("SKU-X", 5, false));
        UUID warehouse = send(WAREHOUSES, "warehouse.WarehouseDeactivated.v1", warehouse(4, false));
        UUID location = send(LOCATIONS, "warehouse.LocationDeactivated.v1", location(4, false));
        await().atMost(Duration.ofSeconds(20)).until(() ->
                processed(older) + processed(equal) + processed(warehouse) + processed(location) == 4);

        assertThat(row("product_summary", "product_id", 5)).containsEntry("sku", "SKU-5").containsEntry("active", true);
        assertThat(row("warehouse_summary", "warehouse_id", 5)).containsEntry("active", true);
        assertThat(row("location_summary", "location_id", 5)).containsEntry("active", true);
    }

    /** UC-INVENTORY-019 criterion 4: a redelivered event is skipped by the inbox. */
    @Test
    void aDuplicateEventIsProcessedOnce() {
        UUID eventId = UUID.randomUUID();
        send(PRODUCTS, "catalog.ProductCreated.v1", product("SKU-1", 1, true), eventId);
        Object updatedAt = row("product_summary", "product_id", 1).get("updated_at");
        // the same event ID with a newer version would change the row if the inbox let it through
        send(PRODUCTS, "catalog.ProductCreated.v1", product("SKU-2", 2, true), eventId);
        UUID last = send(PRODUCTS, "catalog.SomethingNew.v1", "{}"); // an unknown type is ignored
        await().atMost(Duration.ofSeconds(20)).until(() -> processed(last) == 1);

        assertThat(processed(eventId)).isEqualTo(1);
        assertThat(row("product_summary", "product_id", 1)).containsEntry("updated_at", updatedAt)
                .containsEntry("sku", "SKU-1");
    }

    /** UC-INVENTORY-019 E1 and TL-9: what can never be processed is dead-lettered; later messages are handled. */
    @Test
    void unusableEventsAreDeadLettered() {
        try (var products = KafkaTestSupport.consumer(kafkaBootstrapServers(), PRODUCTS + ".dlt");
             var warehouses = KafkaTestSupport.consumer(kafkaBootstrapServers(), WAREHOUSES + ".dlt");
             var locations = KafkaTestSupport.consumer(kafkaBootstrapServers(), LOCATIONS + ".dlt")) {
            UUID noVersion = send(PRODUCTS, "catalog.ProductCreated.v1",
                    product("SKU-1", 1, true).replace("\"version\":1", "\"other\":1"));
            UUID noAddress = send(WAREHOUSES, "warehouse.WarehouseCreated.v1",
                    warehouse(1, true).replace("\"address\"", "\"other\""));
            UUID unknownType = send(LOCATIONS, "warehouse.LocationCreated.v1",
                    location(1, true).replace("STORAGE", "FREEZER"));
            kafka.send(LOCATIONS, id.toString(), "not json " + id).join();

            awaitDeadLettered(products, noVersion.toString());
            awaitDeadLettered(warehouses, noAddress.toString());
            awaitDeadLettered(locations, unknownType.toString(), "not json " + id);
            assertThat(processed(noVersion) + processed(noAddress) + processed(unknownType)).isZero();
        }
        send(PRODUCTS, "catalog.ProductCreated.v1", product("SKU-1", 1, true));
        row("product_summary", "product_id", 1);
    }

    /** UC-INVENTORY-019 E2 and TL-9: a failing database is tried 3 times, then the record goes to the DLT. */
    @Test
    void aDatabaseErrorIsRetriedThenDeadLettered() {
        executeAsOwner("CREATE SEQUENCE failed_writes");
        executeAsOwner("""
                CREATE FUNCTION fail_write() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN PERFORM nextval('failed_writes'); RAISE EXCEPTION 'unavailable'; END $$""");
        executeAsOwner("CREATE TRIGGER fail_write BEFORE INSERT ON location_summary FOR EACH ROW "
                + "WHEN (NEW.code = 'FAIL') EXECUTE FUNCTION fail_write()");
        try (var locations = KafkaTestSupport.consumer(kafkaBootstrapServers(), LOCATIONS + ".dlt")) {
            UUID failing = send(LOCATIONS, "warehouse.LocationCreated.v1", location(1, true).replace("A-01", "FAIL"));

            awaitDeadLettered(locations, failing.toString());
            assertThat(jdbc.sql("SELECT last_value FROM failed_writes").query(Long.class).single()).isEqualTo(3);
            assertThat(processed(failing)).isZero();
        } finally {
            executeAsOwner("DROP FUNCTION fail_write() CASCADE");
            executeAsOwner("DROP SEQUENCE failed_writes");
        }
    }

    /** The topic is shared by all tests, so records are collected until each expected one is among them. */
    private static void awaitDeadLettered(KafkaConsumer<String, String> consumer, String... fragments) {
        var values = new ArrayList<String>();
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            consumer.poll(Duration.ofMillis(200)).forEach(r -> values.add(r.value()));
            for (String fragment : fragments) {
                assertThat(values).anyMatch(value -> value.contains(fragment));
            }
        });
    }

    private String product(String sku, int version, boolean active) {
        return """
                {"productId":"%s","sellerId":"%s","sku":"%s","name":"Mug","barcode":"12345670",
                 "trackingMode":"SERIALIZED","active":%s,"trackingModeLocked":true,"weightGrams":1,"lengthMm":1,
                 "widthMm":1,"heightMm":1,"version":%d,"occurredAt":"2026-10-07T14:03:22.123Z"}
                """.formatted(id, owner, sku, active, version);
    }

    private String warehouse(int version, boolean active) {
        return """
                {"warehouseId":"%s","code":"WH1","name":"Main",
                 "address":{"line1":"Street 1","city":"Izmir","postalCode":"35000","country":"TR"},
                 "timeZone":"Europe/Istanbul","defaultForInbound":true,"active":%s,"version":%d,
                 "occurredAt":"2026-10-07T14:03:22.123Z"}
                """.formatted(id, active, version);
    }

    private String location(int version, boolean active) {
        return """
                {"locationId":"%s","warehouseId":"%s","code":"A-01","type":"STORAGE","active":%s,"version":%d,
                 "occurredAt":"2026-10-07T14:03:22.123Z"}
                """.formatted(id, owner, active, version);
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

    private Map<String, Object> stock() {
        return jdbc.sql("SELECT * FROM product_stock WHERE product_id = ?").param(id).query().singleRow();
    }

    private int processed(UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM processed_event WHERE event_id = ?").param(eventId)
                .query(Integer.class).single();
    }
}
