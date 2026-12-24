package com.wfp.warehouse.task.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.wfp.warehouse.common.inbox.NonRetryableEventException;
import com.wfp.warehouse.support.KafkaTestSupport;
import com.wfp.warehouse.task.AssignmentReason;
import com.wfp.warehouse.task.TaskAssignmentServiceAccess;
import com.wfp.warehouse.task.TaskTestBase;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;

/**
 * UC-WAREHOUSE-022. The payloads have the fields inbound-service's {@code ShipmentEvents} writes (events.md);
 * the type names are written out, so a misspelled constant in the listener fails here.
 */
class InboundTaskEventsIntegrationTest extends TaskTestBase {

    private static final String TOPIC = "inbound.inbound-shipment.events";

    @Autowired InboundShipmentListener listener;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired TaskAssignmentServiceAccess assignment;

    /** One shipment and the events inbound publishes for it; {@code time} grows with every event made. */
    private final class Shipment {
        final UUID id = UUID.randomUUID();
        final UUID seller = UUID.randomUUID();
        final UUID warehouse;
        final UUID product = UUID.randomUUID();
        private Instant clock = Instant.parse("2026-03-01T08:00:00Z");

        Shipment(UUID warehouse) {
            this.warehouse = warehouse;
        }

        private String event(String name, Map<String, Object> payload) {
            clock = clock.plusSeconds(60);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("shipmentId", id.toString());
            data.put("shipmentNumber", "IN-000042");
            data.put("sellerId", seller.toString());
            data.put("warehouseId", warehouse.toString());
            data.putAll(payload);
            Map<String, Object> envelope = new LinkedHashMap<>();
            envelope.put("specversion", "1.0");
            envelope.put("id", UUID.randomUUID().toString());
            envelope.put("source", "/inbound-service");
            envelope.put("type", "inbound." + name + ".v1");
            envelope.put("subject", id.toString());
            envelope.put("time", clock.toString());
            envelope.put("sellerid", seller.toString());
            envelope.put("data", data);
            return json.writeValueAsString(envelope);
        }

        private Map<String, Object> line(String quantityName, int quantity) {
            return Map.of("lineId", UUID.randomUUID().toString(), "productId", product.toString(), "sku", "SKU-1",
                    "trackingMode", "QUANTITY", quantityName, quantity);
        }

        String submitted() {
            return event("InboundShipmentSubmitted", Map.of("expectedArrivalDate", "2026-03-05",
                    "lines", List.of(line("expectedQuantity", 10)), "packageCount", 2, "packages", List.of(),
                    "submittedAt", "2026-03-01T08:00:00.000Z"));
        }

        String received(String user) {
            return event("InboundShipmentReceived", Map.of("lines", List.of(line("receivedQuantity", 9)),
                    "hasDiscrepancy", true, "packagesReceivedCount", 2, "receivedByUserId", user,
                    "receivedAt", "2026-03-02T09:00:00.000Z"));
        }

        String inspected(String user, int accepted) {
            return event("InboundShipmentInspected", Map.of("lines", List.of(line("acceptedQuantity", accepted)),
                    "inspectedByUserId", user, "inspectedAt", "2026-03-02T10:00:00.000Z"));
        }

        String completed(String user) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("lines", List.of(line("putAwayQuantity", 8)));
            if (user != null) {
                payload.put("completedByUserId", user);
            }
            payload.put("completedAt", "2026-03-02T11:00:00.000Z");
            return event("InboundShipmentCompleted", payload);
        }

        String cancelled(Map<String, Object> reason) {
            Map<String, Object> payload = new LinkedHashMap<>(reason);
            payload.put("previousStatus", "SUBMITTED");
            payload.put("cancelledByUserId", UUID.randomUUID().toString());
            payload.put("cancelledAt", "2026-03-02T12:00:00.000Z");
            return event("InboundShipmentCancelled", payload);
        }

        UUID task(String type) {
            return jdbc.sql("SELECT id FROM task WHERE source_id = ? AND type = ?").params(id, type)
                    .query(UUID.class).single();
        }

        /** "TYPE:STATUS" of every task of the shipment. */
        List<String> tasks() {
            return jdbc.sql("SELECT type || ':' || status FROM task WHERE source_id = ? ORDER BY created_at, id")
                    .param(id).query(String.class).list();
        }

        String contextStatus() {
            return jdbc.sql("SELECT source_status FROM task_source_context WHERE source_id = ?").param(id)
                    .query(String.class).single();
        }

        JsonNode contextColumn(String column) {
            return json.readTree(jdbc.sql("SELECT " + column + "::text FROM task_source_context WHERE source_id = ?")
                    .param(id).query(String.class).single());
        }
    }

    private Object column(UUID task, String column) {
        return jdbc.sql("SELECT " + column + "::text FROM task WHERE id = ?").param(task)
                .query((rs, i) -> java.util.Optional.ofNullable(rs.getString(1))).single().orElse(null);
    }

    private Callable<Void> handling(String event) {
        return () -> {
            listener.onMessage(event);
            return null;
        };
    }

    @Test
    void ac022_wholeFlowOverKafka_withActorsContextAndEnvelopes() {
        UUID warehouse = warehouse();
        worker(warehouse);
        var shipment = new Shipment(warehouse);
        UUID receiver = UUID.randomUUID();
        UUID inspector = UUID.randomUUID();
        String submitted = shipment.submitted();

        kafka.send(TOPIC, shipment.id.toString(), submitted);
        kafka.send(TOPIC, shipment.id.toString(), submitted); // redelivery
        await().atMost(Duration.ofSeconds(30)).until(() -> !shipment.tasks().isEmpty());
        kafka.send(TOPIC, shipment.id.toString(), shipment.received(receiver.toString()));
        kafka.send(TOPIC, shipment.id.toString(), shipment.inspected(inspector.toString(), 8));
        kafka.send(TOPIC, shipment.id.toString(), shipment.event("InboundPutAwayRecorded", Map.of()));
        kafka.send(TOPIC, shipment.id.toString(), shipment.completed(null));
        await().atMost(Duration.ofSeconds(30)).until(() -> shipment.tasks()
                .equals(List.of("RECEIVING:COMPLETED", "INSPECTION:COMPLETED", "PUT_AWAY:COMPLETED")));

        UUID receiving = shipment.task("RECEIVING");
        assertThat(column(receiving, "source_number")).isEqualTo("IN-000042");
        assertThat(column(receiving, "completed_by_user_id")).isEqualTo(receiver.toString());
        assertThat(column(shipment.task("INSPECTION"), "completed_by_user_id")).isEqualTo(inspector.toString());
        assertThat(column(shipment.task("PUT_AWAY"), "completed_by_user_id")).isNull();
        assertThat(typesOf(receiving)).containsExactly("TaskCreated", "TaskCompleted");

        JsonNode completed = eventsOf(receiving).getLast();
        assertThat(completed.path("sellerid").asString()).isEqualTo(shipment.seller.toString());
        assertThat(completed.path("subject").asString()).isEqualTo(receiving.toString());
        assertThat(completed.path("data").path("taskType").asString()).isEqualTo("RECEIVING");
        assertThat(completed.path("data").path("sourceType").asString()).isEqualTo("INBOUND_SHIPMENT");
        assertThat(completed.path("data").path("sourceId").asString()).isEqualTo(shipment.id.toString());
        assertThat(completed.path("data").path("completedByUserId").asString()).isEqualTo(receiver.toString());
        assertThat(completed.path("data").path("completedAt").asString()).isEqualTo("2026-03-02T09:00:00.000Z");
        assertThat(eventsOf(shipment.task("PUT_AWAY")).getLast().path("data").has("completedByUserId")).isFalse();

        assertThat(shipment.contextStatus()).isEqualTo("COMPLETED");
        assertThat(shipment.contextColumn("attributes").path("expectedArrivalDate").asString())
                .isEqualTo("2026-03-05");
        assertThat(shipment.contextColumn("attributes").path("packageCount").asInt()).isEqualTo(2);
        assertThat(shipment.contextColumn("attributes").path("hasDiscrepancy").asBoolean()).isTrue();
        assertThat(shipment.contextColumn("lines").get(0).path("quantity").asInt()).isEqualTo(8);
        assertThat(shipment.contextColumn("lines").get(0).path("sku").asString()).isEqualTo("SKU-1");
    }

    @Test
    void ac022_3and5_nothingAccepted_noPutAway_andItsCompletionIsANoOp() {
        var shipment = new Shipment(warehouse());

        listener.onMessage(shipment.submitted());
        listener.onMessage(shipment.received(UUID.randomUUID().toString()));
        listener.onMessage(shipment.inspected("system:inbound-service", 0));
        listener.onMessage(shipment.completed(null));

        assertThat(shipment.tasks()).containsExactly("RECEIVING:COMPLETED", "INSPECTION:COMPLETED");
        assertThat(shipment.contextStatus()).isEqualTo("COMPLETED");
        // a system actor is stored as NULL and published as it came (BR-3)
        assertThat(column(shipment.task("INSPECTION"), "completed_by_user_id")).isNull();
        assertThat(eventsOf(shipment.task("INSPECTION")).getLast().path("data").path("completedByUserId").asString())
                .isEqualTo("system:inbound-service");
    }

    @Test
    void ac022_4_putAwayCompletionKeepsTheActor_andStartedTasksAreCompletedToo() {
        UUID warehouse = warehouse();
        var shipment = new Shipment(warehouse);
        UUID user = UUID.randomUUID();
        listener.onMessage(shipment.submitted());
        listener.onMessage(shipment.received(user.toString()));
        listener.onMessage(shipment.inspected(user.toString(), 8));
        UUID putAway = shipment.task("PUT_AWAY");
        UUID worker = worker(warehouse);
        jdbc.sql("UPDATE task SET status = 'IN_PROGRESS', assignee_staff_member_id = :w, assigned_at = now(), "
                        + "started_at = now(), started_by_staff_member_id = :w WHERE id = :id")
                .param("w", worker).param("id", putAway).update();

        listener.onMessage(shipment.completed(user.toString()));

        assertThat(column(putAway, "status")).isEqualTo("COMPLETED");
        assertThat(column(putAway, "completed_by_user_id")).isEqualTo(user.toString());
        assertThat(column(putAway, "assignee_staff_member_id")).isEqualTo(worker.toString());
    }

    @Test
    void ac022_6_cancellationCancelsEveryOpenTask_withTheReasonCodeOfStaffOrTheTextOfTheSeller() {
        UUID warehouse = warehouse();
        var byStaff = new Shipment(warehouse);
        var bySeller = new Shipment(warehouse);
        listener.onMessage(byStaff.submitted());
        listener.onMessage(bySeller.submitted());

        listener.onMessage(byStaff.cancelled(Map.of("reasonCode", "NOT_ARRIVED")));
        listener.onMessage(bySeller.cancelled(Map.of("reason", "Sent by mistake")));

        assertThat(byStaff.tasks()).containsExactly("RECEIVING:CANCELLED");
        assertThat(column(byStaff.task("RECEIVING"), "cancel_reason")).isEqualTo("NOT_ARRIVED");
        assertThat(column(bySeller.task("RECEIVING"), "cancel_reason")).isEqualTo("Sent by mistake");
        assertThat(typesOf(byStaff.task("RECEIVING"))).containsExactly("TaskCreated", "TaskCancelled");
        var data = eventsOf(byStaff.task("RECEIVING")).getLast().path("data");
        assertThat(data.path("reason").asString()).isEqualTo("NOT_ARRIVED");
        assertThat(data.path("cancelledAt").asString()).isEqualTo("2026-03-02T12:00:00.000Z");
        assertThat(byStaff.contextStatus()).isEqualTo("CANCELLED");

        // E2: results and another cancellation for closed tasks change nothing
        listener.onMessage(byStaff.received(UUID.randomUUID().toString()));
        listener.onMessage(byStaff.cancelled(Map.of()));
        assertThat(byStaff.tasks()).containsExactly("RECEIVING:CANCELLED");
        assertThat(typesOf(byStaff.task("RECEIVING"))).containsExactly("TaskCreated", "TaskCancelled");
    }

    @Test
    void a3_cancellationBeforeTheCreatingEvent_createsNothingLater() {
        var shipment = new Shipment(warehouse());
        String submitted = shipment.submitted();

        listener.onMessage(shipment.cancelled(Map.of()));
        listener.onMessage(submitted);

        assertThat(shipment.tasks()).isEmpty();
        assertThat(shipment.contextStatus()).isEqualTo("CANCELLED");
    }

    @Test
    void outOfOrder_aResultBeforeItsPredecessor_neverReopensPassedWork() {
        var shipment = new Shipment(warehouse());
        String submitted = shipment.submitted();
        String received = shipment.received(UUID.randomUUID().toString());
        String inspected = shipment.inspected(UUID.randomUUID().toString(), 8);

        listener.onMessage(inspected);
        assertThat(shipment.tasks()).containsExactly("PUT_AWAY:UNASSIGNED");
        listener.onMessage(received);
        listener.onMessage(submitted);

        assertThat(shipment.tasks()).containsExactly("PUT_AWAY:UNASSIGNED");
        assertThat(shipment.contextStatus()).isEqualTo("INSPECTED");
        // BR-5: the older events do not overwrite the newer lines
        assertThat(shipment.contextColumn("lines").get(0).path("quantity").asInt()).isEqualTo(8);
    }

    @Test
    void outOfOrder_aCompletionBeforeTheInspection_opensNoPutAway_andALateResultStillClosesItsTask() {
        var shipment = new Shipment(warehouse());
        listener.onMessage(shipment.submitted());
        String received = shipment.received(UUID.randomUUID().toString());
        String inspected = shipment.inspected(UUID.randomUUID().toString(), 8);

        listener.onMessage(shipment.completed(UUID.randomUUID().toString()));
        listener.onMessage(inspected);
        assertThat(shipment.tasks()).containsExactly("RECEIVING:UNASSIGNED");
        listener.onMessage(received);

        assertThat(shipment.tasks()).containsExactly("RECEIVING:COMPLETED");
        assertThat(shipment.contextStatus()).isEqualTo("COMPLETED");
    }

    @Test
    void a5_aSecondSubmittedEventWithAnotherIdCreatesNoSecondTask() {
        var shipment = new Shipment(warehouse());

        listener.onMessage(shipment.submitted());
        listener.onMessage(shipment.submitted());

        assertThat(shipment.tasks()).containsExactly("RECEIVING:UNASSIGNED");
    }

    @Test
    void theSameEventDeliveredTwiceInParallelCreatesOneTask() throws Exception {
        UUID warehouse = warehouse();
        worker(warehouse);
        var shipment = new Shipment(warehouse);
        String submitted = shipment.submitted();

        overlap(holdDecisionLock(), List.of(handling(submitted), handling(submitted)));

        assertThat(shipment.tasks()).containsExactly("RECEIVING:ASSIGNED");
        assertThat(typesOf(shipment.task("RECEIVING"))).containsExactly("TaskCreated");
    }

    @Test
    void cancellationWhileTheTaskIsBeingCreated_waitsAndCancelsIt() throws Exception {
        UUID warehouse = warehouse();
        worker(warehouse);
        var shipment = new Shipment(warehouse);
        String submitted = shipment.submitted();
        String cancelled = shipment.cancelled(Map.of());

        // the creation stops inside its transaction; the cancellation then has to wait for it
        overlap(holdDecisionLock(), List.of(handling(submitted), handling(cancelled)));

        assertThat(shipment.tasks()).containsExactly("RECEIVING:CANCELLED");
        assertThat(typesOf(shipment.task("RECEIVING"))).containsExactly("TaskCreated", "TaskCancelled");
    }

    @Test
    void aResultArrivingWhileTheSameTaskIsBeingRetried_neitherDeadlocksNorReassigns() throws Exception {
        UUID warehouse = warehouse();
        var shipment = new Shipment(warehouse);
        listener.onMessage(shipment.submitted());
        worker(warehouse);
        String received = shipment.received(UUID.randomUUID().toString());
        List<Callable<Void>> calls = new ArrayList<>();
        calls.add(handling(received)); // holds the RECEIVING row, waits to decide INSPECTION
        calls.add(() -> {
            assignment.retryUnassigned(warehouse, AssignmentReason.WORKER_AVAILABLE);
            return null;
        });

        overlap(holdDecisionLock(), calls);

        assertThat(shipment.tasks()).containsExactly("RECEIVING:COMPLETED", "INSPECTION:ASSIGNED");
        assertThat(typesOf(shipment.task("RECEIVING"))).containsExactly("TaskCreated", "TaskCompleted");
    }

    @Test
    void e1_anUnknownWarehouseOrABrokenPayloadGoesToTheDeadLetterTopic() {
        var unknownWarehouse = new Shipment(UUID.randomUUID());
        assertThatThrownBy(() -> listener.onMessage(unknownWarehouse.submitted()))
                .isInstanceOf(NonRetryableEventException.class);
        var shipment = new Shipment(warehouse());
        assertThatThrownBy(() -> listener.onMessage(shipment.event("InboundShipmentReceived", Map.of())))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> listener.onMessage(shipment.received("not-a-user")))
                .isInstanceOf(NonRetryableEventException.class);
        assertThat(jdbc.sql("SELECT count(*) FROM task_source_context").query(Integer.class).single()).isZero();

        try (var consumer = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            kafka.send(TOPIC, unknownWarehouse.id.toString(), unknownWarehouse.submitted());
            await().atMost(Duration.ofSeconds(30)).until(() -> KafkaTestSupport
                    .poll(consumer, 1, Duration.ofSeconds(1)).stream()
                    .anyMatch(r -> r.value().contains(unknownWarehouse.id.toString())));
        }
    }
}
