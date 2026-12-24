package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.wfp.fulfillment.support.KafkaTestSupport;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * UC-FULFILLMENT-008: a started picking task moves the order to PICKING. The races run as real parallel transactions
 * on PostgreSQL: a second connection holds the order row, so that both competitors have read the old state and wait
 * at their write.
 */
@ExtendWith(OutputCaptureExtension.class)
class TaskStartedIntegrationTest extends TaskStartedTestBase {

    private static final String CANCELLED = "fulfillment.FulfillmentOrderCancelled.v1";

    @Autowired KafkaTemplate<Object, Object> kafka;
    @Autowired TaskListener tasks;

    private final ExecutorService threads = Executors.newFixedThreadPool(2);

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
    }

    /** Criterion 1 and 2, BR-2, BR-3. */
    @Test
    void aStartedPickingTaskMovesTheOrderToPicking() throws Exception {
        Placed order = ready();
        long outbox = outboxRows(order.id());
        Map<String, Object> data = task(order.id());

        send(UUID.randomUUID(), data);

        await().atMost(Duration.ofSeconds(30)).until(() -> status(order.id()).equals("PICKING"));
        assertThat(row(order.id()))
                .containsEntry("picking_task_id", data.get("taskId"))
                .containsEntry("picking_started_by", workerId)
                .containsEntry("picking_started_at", Timestamp.from(Instant.parse(STARTED_AT)))
                .containsEntry("updated_by", null)
                .containsEntry("version", 2L);
        assertThat(outboxRows(order.id())).isEqualTo(outbox);
        Result seen = read(seller, "/" + order.id());
        assertThat(seen.body().get("status").asString()).isEqualTo("PICKING");
        assertThat(seen.body().get("pickingStartedAt").asString()).startsWith("2026-12-24T11:00:00");
        assertThat(seen.body().propertyNames()).doesNotContain("pickingTaskId", "pickingStartedBy");
        Result cancel = cancel(order.id(), 2);
        assertThat(cancel.status()).isEqualTo(409);
        assertThat(cancel.body().get("code").asString()).isEqualTo("CANCELLATION_NOT_ALLOWED");
    }

    /** A2: return-to-seller orders are picked like the others. */
    @Test
    void aReturnToSellerOrderMovesToPickingToo() throws Exception {
        Placed order = ready();
        jdbc.sql("""
                UPDATE fulfillment_order SET order_type = 'RETURN_TO_SELLER', quarantine_lot_id = ?,
                    order_number = replace(order_number, 'FO-', 'RS-'), external_order_reference = NULL,
                    sales_channel = NULL, reservation_id = NULL, created_by = NULL
                WHERE id = ?
                """).params(UUID.randomUUID(), order.id()).update();

        tasks.onTaskEvent(taskEvent(UUID.randomUUID(), task(order.id())));

        assertThat(status(order.id())).isEqualTo("PICKING");
    }

    /** Criterion 3, A2, BR-1: also a task that starts before the order is ready or after it has moved on. */
    @ParameterizedTest
    @CsvSource({"AWAITING_RESERVATION", "ON_HOLD", "PICKING", "PICKED", "CANCELLED"})
    void anOrderThatIsNotReadyForPickingStaysAsItIs(String status) throws Exception {
        Placed order = switch (status) {
            case "AWAITING_RESERVATION" -> placed(2);
            case "ON_HOLD" -> onHold();
            default -> ready();
        };
        switch (status) {
            case "PICKING" -> tasks.onTaskEvent(taskEvent(UUID.randomUUID(), task(order.id())));
            case "PICKED" -> jdbc.sql("""
                    UPDATE fulfillment_order SET status = 'PICKED', picked_at = now(), picked_by = ? WHERE id = ?
                    """).params(workerId, order.id()).update();
            case "CANCELLED" -> assertThat(cancel(order.id(), 1).status()).isEqualTo(200);
            default -> { }
        }
        Map<String, Object> before = row(order.id());
        UUID eventId = UUID.randomUUID();

        tasks.onTaskEvent(taskEvent(eventId, task(order.id())));

        assertThat(row(order.id())).isEqualTo(before);
        assertThat(processed(eventId)).isEqualTo(1);
    }

    /** Criterion 4, A1. */
    @ParameterizedTest
    @CsvSource({"PACKING,FULFILLMENT_ORDER", "PICKING,INBOUND_SHIPMENT", "DISPOSAL,QUARANTINE_LOT",
            "RECEIVING,INBOUND_SHIPMENT", "SOMETHING_NEW,FULFILLMENT_ORDER"})
    void otherTasksAreIgnored(String taskType, String sourceType) throws Exception {
        Placed order = ready();
        Map<String, Object> data = task(order.id());
        data.put("taskType", taskType);
        data.put("sourceType", sourceType);
        UUID eventId = UUID.randomUUID();

        tasks.onTaskEvent(taskEvent(eventId, data));

        assertThat(status(order.id())).isEqualTo("READY_FOR_PICKING");
        assertThat(version(order.id())).isEqualTo(1);
        assertThat(processed(eventId)).isEqualTo(1);
    }

    /** Criterion 5: a redelivery, also one that names another starter. */
    @Test
    void aDuplicateEventIsProcessedOnce() throws Exception {
        Placed order = ready();
        UUID eventId = UUID.randomUUID();
        Map<String, Object> data = task(order.id());
        String event = taskEvent(eventId, data);
        data.put("startedByUserId", UUID.randomUUID());

        tasks.onTaskEvent(event);
        tasks.onTaskEvent(taskEvent(eventId, data));

        assertThat(row(order.id())).containsEntry("picking_started_by", workerId).containsEntry("version", 2L);
        assertThat(processed(eventId)).isEqualTo(1);
    }

    /** Criterion 6, E2, E3, TL-9: straight to the dead-letter topic on the first delivery, nothing changed. */
    @Test
    void anImpossibleOrUnreadableEventIsDeadLettered(CapturedOutput output) throws Exception {
        Placed order = ready();
        Map<UUID, String> bad = new LinkedHashMap<>();
        add(bad, task(UUID.randomUUID()));
        Map<String, Object> data = task(order.id());
        data.put("sellerId", UUID.randomUUID());
        add(bad, data);
        data = task(order.id());
        data.put("warehouseId", UUID.randomUUID());
        add(bad, data);
        data = task(order.id());
        data.remove("startedByUserId");
        add(bad, data);
        data = task(order.id());
        data.put("sourceId", "not-a-uuid");
        add(bad, data);
        UUID garbage = UUID.randomUUID();
        bad.put(garbage, "{\"id\":\"" + garbage + "\",\"type\":");

        executeAsOwner("CREATE SEQUENCE task_deliveries");
        executeAsOwner("""
                CREATE FUNCTION count_task_delivery() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN PERFORM nextval('task_deliveries'); RETURN NEW; END $$""");
        executeAsOwner("CREATE TRIGGER count_task_delivery BEFORE INSERT ON processed_event FOR EACH ROW "
                + "WHEN (NEW.topic = 'warehouse.task.events') EXECUTE FUNCTION count_task_delivery()");
        try (var deadLetters = KafkaTestSupport.consumer(kafkaBootstrapServers(), TaskListener.TOPIC + ".dlt")) {
            bad.values().forEach(event -> kafka.send(TaskListener.TOPIC, order.id().toString(), event).join());
            var values = new ArrayList<String>();
            await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
                deadLetters.poll(Duration.ofMillis(200)).forEach(r -> values.add(r.value()));
                for (UUID eventId : bad.keySet()) {
                    assertThat(values).anyMatch(value -> value.contains(eventId.toString()));
                }
            });

            // one delivery each (a retry would insert into the inbox again); the unreadable one never gets that far
            assertThat(jdbc.sql("SELECT last_value FROM task_deliveries").query(Long.class).single())
                    .isEqualTo(bad.size() - 1);
            assertThat(bad.keySet()).allSatisfy(eventId -> assertThat(processed(eventId)).isZero());
        } finally {
            executeAsOwner("DROP FUNCTION count_task_delivery() CASCADE");
            executeAsOwner("DROP SEQUENCE task_deliveries");
        }
        assertThat(output).contains("ERROR", "Dead-lettering record " + TaskListener.TOPIC);
        assertThat(status(order.id())).isEqualTo("READY_FOR_PICKING");
        assertThat(version(order.id())).isEqualTo(1);
    }

    /** E1: the cancellation writes first; the event loses, is delivered again and is then ignored. */
    @Test
    void aCancellationThatCommitsFirstBeatsTheStartOfPicking() throws Exception {
        Placed order = ready();
        UUID eventId = UUID.randomUUID();
        Future<Result> cancelled;
        try (Connection blocker = lock(order.id())) {
            cancelled = threads.submit(() -> cancel(order.id(), 1));
            awaitBlocked(1);
            send(eventId, task(order.id()));
            awaitBlocked(2);
            blocker.commit();
        }
        assertThat(cancelled.get(30, TimeUnit.SECONDS).status()).isEqualTo(200);
        await().atMost(Duration.ofSeconds(30)).until(() -> processed(eventId) == 1);

        assertThat(row(order.id())).containsEntry("status", "CANCELLED").containsEntry("picking_task_id", null)
                .containsEntry("version", 2L);
    }

    /** E1: the start of picking writes first, so the cancellation is based on a replaced version. */
    @Test
    void aStartOfPickingThatCommitsFirstBeatsTheCancellation() throws Exception {
        Placed order = ready();
        String event = taskEvent(UUID.randomUUID(), task(order.id()));
        Future<?> started;
        Future<Result> cancelled;
        try (Connection blocker = lock(order.id())) {
            started = threads.submit(() -> tasks.onTaskEvent(event));
            awaitBlocked(1);
            cancelled = threads.submit(() -> cancel(order.id(), 1));
            awaitBlocked(2);
            blocker.commit();
        }
        started.get(30, TimeUnit.SECONDS);
        Result result = cancelled.get(30, TimeUnit.SECONDS);

        assertThat(result.status()).isEqualTo(409);
        assertThat(result.body().get("code").asString()).isEqualTo("CONCURRENT_MODIFICATION");
        assertThat(status(order.id())).isEqualTo("PICKING");
        assertThat(published(order.id(), CANCELLED)).isEmpty();
        assertThat(audited(order.id(), "FULFILLMENT_ORDER_CANCELLED")).isEmpty();
    }

    /** A rebalance can hand the same record to two consumers: the second waits at the inbox row and is skipped. */
    @Test
    void theSameEventDeliveredTwiceAtOnceIsAppliedOnce() throws Exception {
        Placed order = ready();
        String event = taskEvent(UUID.randomUUID(), task(order.id()));
        Future<?> first;
        Future<?> second;
        try (Connection blocker = lock(order.id())) {
            first = threads.submit(() -> tasks.onTaskEvent(event));
            second = threads.submit(() -> tasks.onTaskEvent(event));
            awaitBlocked(2);
            blocker.commit();
        }
        first.get(30, TimeUnit.SECONDS);
        second.get(30, TimeUnit.SECONDS);

        assertThat(row(order.id())).containsEntry("status", "PICKING").containsEntry("version", 2L);
    }

    private void add(Map<UUID, String> events, Map<String, Object> data) {
        UUID id = UUID.randomUUID();
        events.put(id, taskEvent(id, data));
    }

    private void send(UUID eventId, Map<String, Object> data) {
        kafka.send(TaskListener.TOPIC, data.get("taskId").toString(), taskEvent(eventId, data)).join();
    }

    private long outboxRows(UUID orderId) {
        return jdbc.sql("SELECT count(*) FROM outbox_event WHERE message_key = ?").param(orderId.toString())
                .query(Long.class).single();
    }

    private Result cancel(UUID orderId, long version) throws Exception {
        var response = mvc.perform(post(ORDERS + "/" + orderId + "/cancel").header("Authorization", seller)
                .contentType("application/json").content("{\"version\":" + version + "}")).andReturn().getResponse();
        return new Result(response.getStatus(), json.readTree(response.getContentAsString()), null);
    }

    private static Connection lock(UUID orderId) throws SQLException {
        Connection connection = openConnection();
        connection.setAutoCommit(false);
        try (PreparedStatement statement =
                     connection.prepareStatement("SELECT id FROM fulfillment_order WHERE id = ? FOR UPDATE")) {
            statement.setObject(1, orderId);
            statement.executeQuery();
        }
        return connection;
    }

    private void awaitBlocked(int sessions) {
        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.sql("""
                SELECT count(*) FROM pg_stat_activity
                WHERE datname = current_database() AND wait_event_type = 'Lock'
                """).query(Integer.class).single() == sessions);
    }
}
