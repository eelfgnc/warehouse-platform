package com.wfp.fulfillment.readmodel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.wfp.fulfillment.support.IntegrationTestBase;
import com.wfp.fulfillment.support.KafkaTestSupport;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;

/** UC-FULFILLMENT-013, through Kafka. The event types are copied from architecture/services/events.md. */
class ProductListenerIntegrationTest extends IntegrationTestBase {

    private static final String TOPIC = "catalog.product.events";

    @Autowired KafkaTemplate<Object, Object> kafka;
    @Autowired JdbcClient jdbc;
    @Autowired ProductSummaryStore store;

    private final UUID id = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();

    @ParameterizedTest
    @ValueSource(strings = {"Created", "Updated", "Deactivated", "Reactivated"})
    void everyProductEventStoresTheSnapshot(String change) {
        send("catalog.Product" + change + ".v1", product("SKU-1", 3, true));

        assertThat(row(3)).containsEntry("seller_id", owner).containsEntry("sku", "SKU-1")
                .containsEntry("name", "Mug").containsEntry("tracking_mode", "SERIALIZED")
                .containsEntry("tracking_mode_locked", true).containsEntry("active", true)
                .containsEntry("source_occurred_at", Timestamp.from(Instant.parse("2026-10-07T14:03:22.123Z")));
    }

    /**
     * UC-FULFILLMENT-013 criterion 1, the read-model part: what order creation reads is there for the product's own
     * seller and for nobody else.
     */
    @Test
    void aCreatedProductCanBeLookedUpByItsSellerOnly() {
        send("catalog.ProductCreated.v1", product("SKU-1", 1, true));
        row(1);

        var expected = new ProductSummary(id, "SKU-1", "Mug", TrackingMode.SERIALIZED, true);
        assertThat(store.findOwn(owner, List.of(id, UUID.randomUUID()))).containsExactly(expected);
        assertThat(store.findOwn(UUID.randomUUID(), List.of(id))).isEmpty();
        assertThat(store.findOwn(owner, List.of())).isEmpty();
    }

    /**
     * UC-FULFILLMENT-013 criterion 2 and BR-3, the read-model part: deactivation clears the flag that order creation
     * and retry check, and keeps the row. Reactivation sets it again.
     */
    @Test
    void deactivationClearsTheActiveFlagAndReactivationSetsIt() {
        send("catalog.ProductCreated.v1", product("SKU-1", 1, true));
        send("catalog.ProductDeactivated.v1", product("SKU-1", 2, false));
        row(2);
        assertThat(store.findOwn(owner, List.of(id))).extracting(ProductSummary::active).containsExactly(false);

        send("catalog.ProductReactivated.v1", product("SKU-1", 3, true));
        row(3);
        assertThat(store.findOwn(owner, List.of(id))).extracting(ProductSummary::active).containsExactly(true);
    }

    /** UC-FULFILLMENT-013 criterion 3, A2: only a newer version changes the row; older and equal ones are processed. */
    @Test
    void outOfOrderEventsLeaveTheNewestState() {
        send("catalog.ProductUpdated.v1", product("SKU-5", 5, true));
        row(5);

        UUID older = send("catalog.ProductDeactivated.v1", product("SKU-4", 4, false));
        UUID equal = send("catalog.ProductUpdated.v1", product("SKU-X", 5, false));
        await().atMost(Duration.ofSeconds(20)).until(() -> processed(older) + processed(equal) == 2);

        assertThat(row(5)).containsEntry("sku", "SKU-5").containsEntry("active", true);
    }

    /** UC-FULFILLMENT-013 criterion 4: a redelivered event is skipped by the inbox. */
    @Test
    void aDuplicateEventIsProcessedOnce() {
        UUID eventId = UUID.randomUUID();
        send("catalog.ProductCreated.v1", product("SKU-1", 1, true), eventId);
        Object updatedAt = row(1).get("updated_at");
        // the same event ID with a newer version would change the row if the inbox let it through
        send("catalog.ProductCreated.v1", product("SKU-2", 2, true), eventId);
        UUID last = send("catalog.SomethingNew.v1", "{}"); // an unknown type is ignored
        await().atMost(Duration.ofSeconds(20)).until(() -> processed(last) == 1);

        assertThat(processed(eventId)).isEqualTo(1);
        assertThat(row(1)).containsEntry("updated_at", updatedAt).containsEntry("sku", "SKU-1");
    }

    /** UC-FULFILLMENT-013 E1 and TL-9: what can never be processed is dead-lettered; later messages are handled. */
    @Test
    void unusableEventsAreDeadLettered() {
        try (var deadLetters = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            var expected = new ArrayList<String>();
            for (String field : List.of("productId", "sellerId", "sku", "name", "trackingMode", "active", "version",
                    "occurredAt")) {
                String data = product("SKU-1", 1, true).replace("\"" + field + "\"", "\"other\"");
                expected.add(send("catalog.ProductCreated.v1", data).toString());
            }
            expected.add(send("catalog.ProductCreated.v1",
                    product("SKU-1", 1, true).replace("SERIALIZED", "BATCH")).toString());
            kafka.send(TOPIC, id.toString(), "not json " + id).join();
            expected.add("not json " + id);

            awaitDeadLettered(deadLetters, expected);
            assertThat(expected.subList(0, expected.size() - 1))
                    .allSatisfy(eventId -> assertThat(processed(UUID.fromString(eventId))).isZero());
        }
        send("catalog.ProductCreated.v1", product("SKU-1", 1, true));
        row(1);
    }

    /** UC-FULFILLMENT-013 E1a and TL-9: a failing database is tried 3 times, then the record goes to the DLT. */
    @Test
    void aDatabaseErrorIsRetriedThenDeadLettered() {
        executeAsOwner("CREATE SEQUENCE failed_writes");
        executeAsOwner("""
                CREATE FUNCTION fail_write() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN PERFORM nextval('failed_writes'); RAISE EXCEPTION 'unavailable'; END $$""");
        executeAsOwner("CREATE TRIGGER fail_write BEFORE INSERT ON product_summary FOR EACH ROW "
                + "WHEN (NEW.sku = 'FAIL') EXECUTE FUNCTION fail_write()");
        try (var deadLetters = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            UUID failing = send("catalog.ProductCreated.v1", product("FAIL", 1, true));

            awaitDeadLettered(deadLetters, List.of(failing.toString()));
            assertThat(jdbc.sql("SELECT last_value FROM failed_writes").query(Long.class).single()).isEqualTo(3);
            assertThat(processed(failing)).isZero();
        } finally {
            executeAsOwner("DROP FUNCTION fail_write() CASCADE");
            executeAsOwner("DROP SEQUENCE failed_writes");
        }
    }

    /** The topic is shared by all tests, so records are collected until each expected one is among them. */
    private static void awaitDeadLettered(KafkaConsumer<String, String> consumer, List<String> fragments) {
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

    private UUID send(String type, String data) {
        return send(type, data, UUID.randomUUID());
    }

    private UUID send(String type, String data, UUID eventId) {
        kafka.send(TOPIC, id.toString(), """
                {"specversion":"1.0","id":"%s","source":"/test","type":"%s","subject":"%s",
                 "time":"2026-10-07T14:03:22.123Z","datacontenttype":"application/json","data":%s}
                """.formatted(eventId, type, id, data)).join();
        return eventId;
    }

    /** Waits until the row of {@link #id} has the version. */
    private Map<String, Object> row(long version) {
        var query = jdbc.sql("SELECT * FROM product_summary WHERE product_id = ? AND source_version = ?")
                .params(id, version);
        await().atMost(Duration.ofSeconds(20)).until(() -> query.query().listOfRows().size() == 1);
        return query.query().singleRow();
    }

    private int processed(UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM processed_event WHERE event_id = ?").param(eventId)
                .query(Integer.class).single();
    }
}
