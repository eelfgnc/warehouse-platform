package com.wfp.warehouse.task.quarantine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.wfp.warehouse.common.inbox.NonRetryableEventException;
import com.wfp.warehouse.task.TaskTestBase;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;

/**
 * UC-WAREHOUSE-024. inventory-service does not publish these events yet; the payloads follow events.md and the type
 * names are written out, so a misspelled constant in the listener fails here.
 */
class QuarantineTaskEventsIntegrationTest extends TaskTestBase {

    private static final String TOPIC = "inventory.quarantine-lot.events";

    @Autowired QuarantineLotListener listener;
    @Autowired KafkaTemplate<String, String> kafka;

    /** One lot and the events inventory publishes for it; {@code time} grows with every event made. */
    private final class Lot {
        final UUID id = UUID.randomUUID();
        final UUID seller = UUID.randomUUID();
        final UUID warehouse;
        private Instant clock = Instant.parse("2026-03-01T08:00:00Z");

        Lot(UUID warehouse) {
            this.warehouse = warehouse;
        }

        String event(String name, Map<String, Object> payload) {
            clock = clock.plusSeconds(60);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("lotId", id.toString());
            data.put("lotNumber", "QL-000003");
            data.put("sellerId", seller.toString());
            data.put("warehouseId", warehouse.toString());
            data.put("locationId", UUID.randomUUID().toString());
            data.put("locationCode", "Q-01");
            data.put("productId", UUID.randomUUID().toString());
            data.put("sku", "SKU-9");
            data.put("trackingMode", "SERIALIZED");
            data.put("quantity", 1);
            data.put("units", List.of(Map.of("unitId", UUID.randomUUID().toString(), "barcode", "IU-9",
                    "reasonCode", "DAMAGED")));
            data.put("sourceType", "INSPECTION");
            data.put("sourceShipmentNumber", "IN-000042");
            data.putAll(payload);
            Map<String, Object> envelope = new LinkedHashMap<>();
            envelope.put("specversion", "1.0");
            envelope.put("id", UUID.randomUUID().toString());
            envelope.put("source", "/inventory-service");
            envelope.put("type", "inventory." + name + ".v1");
            envelope.put("subject", id.toString());
            envelope.put("time", clock.toString());
            envelope.put("sellerid", seller.toString());
            envelope.put("data", data);
            return json.writeValueAsString(envelope);
        }

        String decided(String decision) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("decision", decision);
            payload.put("decidedByUserId", UUID.randomUUID().toString());
            payload.put("decidedAt", "2026-03-01T08:00:00.000Z");
            if ("RETURN_TO_SELLER".equals(decision)) {
                payload.put("returnRecipient", Map.of("name", "Sam Seller", "phone", "+1 555 0199",
                        "email", "sam@example.com", "address", Map.of("line1", "Street 1", "city", "Town",
                                "country", "TR")));
            }
            return event("QuarantineDispositionDecided", payload);
        }

        String disposed(String user) {
            return event("QuarantineLotDisposed", Map.of("disposedByUserId", user,
                    "disposedAt", "2026-03-02T09:00:00.000Z"));
        }

        List<String> tasks() {
            return jdbc.sql("SELECT type || ':' || status FROM task WHERE source_id = ? ORDER BY created_at, id")
                    .param(id).query(String.class).list();
        }

        UUID task() {
            return jdbc.sql("SELECT id FROM task WHERE source_id = ?").param(id).query(UUID.class).single();
        }

        Optional<String> context(String column) {
            return jdbc.sql("SELECT " + column + "::text FROM task_source_context WHERE source_id = ?").param(id)
                    .query(String.class).optional();
        }
    }

    private String column(UUID task, String column) {
        return jdbc.sql("SELECT " + column + "::text FROM task WHERE id = ?").param(task)
                .query((rs, i) -> Optional.ofNullable(rs.getString(1))).single().orElse(null);
    }

    @Test
    void ac024_1_3and4_disposalIsOpenedAndCompletedOverKafka_alsoWhenNeverStarted() {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        var lot = new Lot(warehouse);
        UUID disposer = UUID.randomUUID();
        String decided = lot.decided("DISPOSE");

        kafka.send(TOPIC, lot.id.toString(), lot.event("QuarantineLotCreated", Map.of()));
        kafka.send(TOPIC, lot.id.toString(), decided);
        kafka.send(TOPIC, lot.id.toString(), decided); // redelivery
        String disposed = lot.disposed(disposer.toString());
        kafka.send(TOPIC, lot.id.toString(), disposed);
        kafka.send(TOPIC, lot.id.toString(), disposed);
        await().atMost(Duration.ofSeconds(30)).until(() -> lot.tasks().equals(List.of("DISPOSAL:COMPLETED")));

        UUID task = lot.task();
        assertThat(column(task, "source_type")).isEqualTo("QUARANTINE_LOT");
        assertThat(column(task, "source_number")).isEqualTo("QL-000003");
        assertThat(column(task, "assignee_staff_member_id")).isEqualTo(worker.toString());
        assertThat(column(task, "completed_by_user_id")).isEqualTo(disposer.toString());
        assertThat(typesOf(task)).containsExactly("TaskCreated", "TaskCompleted");
        assertThat(eventsOf(task).getLast().path("data").path("completedAt").asString())
                .isEqualTo("2026-03-02T09:00:00.000Z");
        assertThat(lot.context("source_status")).contains("DISPOSED");
        JsonNode attributes = json.readTree(lot.context("attributes").orElseThrow());
        assertThat(attributes.path("decision").asString()).isEqualTo("DISPOSE");
        assertThat(attributes.path("locationCode").asString()).isEqualTo("Q-01");
        assertThat(attributes.path("trackingMode").asString()).isEqualTo("SERIALIZED");
        assertThat(attributes.path("sourceShipmentNumber").asString()).isEqualTo("IN-000042");
        JsonNode line = json.readTree(lot.context("lines").orElseThrow()).get(0);
        assertThat(line.path("sku").asString()).isEqualTo("SKU-9");
        assertThat(line.path("quantity").asInt()).isEqualTo(1);
        assertThat(line.path("locationCode").asString()).isEqualTo("Q-01");
        assertThat(line.path("unitCount").asInt()).isEqualTo(1);
    }

    @Test
    void ac024_2_returnToSellerCreatesNoTaskAndStoresNoRecipient() {
        var lot = new Lot(warehouse());

        listener.onMessage(lot.decided("RETURN_TO_SELLER"));

        assertThat(lot.tasks()).isEmpty();
        assertThat(lot.context("source_status")).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE payload::text LIKE ?")
                .param("%" + lot.seller + "%").query(Integer.class).single()).isZero();
    }

    @Test
    void e2_outOfOrder_disposedBeforeTheDecision_completesNothingAndOpensNothingLater() {
        var lot = new Lot(warehouse());
        String decided = lot.decided("DISPOSE");

        listener.onMessage(lot.disposed(UUID.randomUUID().toString()));
        listener.onMessage(decided);

        assertThat(lot.tasks()).isEmpty();
        assertThat(lot.context("source_status")).contains("DISPOSED");
    }

    @Test
    void tl9_unknownValuesBrokenPayloadsAndUnknownWarehousesAreNotRetried() {
        var lot = new Lot(warehouse());
        List<String> bad = List.of(
                new Lot(UUID.randomUUID()).decided("DISPOSE"),
                lot.decided("DONATE"),
                lot.event("QuarantineDispositionDecided", Map.of("decision", "DISPOSE", "trackingMode", "BOX")),
                lot.event("QuarantineDispositionDecided", Map.of()),
                lot.event("QuarantineLotDisposed", Map.of()),
                lot.disposed("not-a-user"));

        bad.forEach(event -> assertThatThrownBy(() -> listener.onMessage(event))
                .isInstanceOf(NonRetryableEventException.class));
        assertThat(jdbc.sql("SELECT count(*) FROM task_source_context").query(Integer.class).single()).isZero();
    }
}
