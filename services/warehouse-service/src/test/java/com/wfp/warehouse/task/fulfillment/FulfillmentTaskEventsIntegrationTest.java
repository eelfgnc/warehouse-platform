package com.wfp.warehouse.task.fulfillment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.wfp.warehouse.common.inbox.NonRetryableEventException;
import com.wfp.warehouse.support.KafkaTestSupport;
import com.wfp.warehouse.task.TaskTestBase;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;

/**
 * UC-WAREHOUSE-023. The payloads of ReadyForPicking, Picked and Cancelled have the fields fulfillment-service's
 * {@code OrderEvents} writes; Packed has no producer yet and follows events.md. The type names are written out, so a
 * misspelled constant in the listener fails here.
 */
class FulfillmentTaskEventsIntegrationTest extends TaskTestBase {

    private static final String TOPIC = "fulfillment.fulfillment-order.events";

    @Autowired FulfillmentOrderListener listener;
    @Autowired KafkaTemplate<String, String> kafka;

    /** One order and the events fulfillment publishes for it; {@code time} grows with every event made. */
    private final class Order {
        final UUID id = UUID.randomUUID();
        final UUID seller = UUID.randomUUID();
        final UUID warehouse;
        final String type;
        final UUID lot;
        final UUID product = UUID.randomUUID();
        private Instant clock = Instant.parse("2026-03-01T08:00:00Z");

        Order(UUID warehouse) {
            this(warehouse, "STANDARD", null);
        }

        Order(UUID warehouse, String type, UUID lot) {
            this.warehouse = warehouse;
            this.type = type;
            this.lot = lot;
        }

        String number() {
            return "STANDARD".equals(type) ? "FO-000007" : "RS-000007";
        }

        String event(String name, Map<String, Object> payload) {
            clock = clock.plusSeconds(60);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("orderId", id.toString());
            data.put("orderNumber", number());
            data.put("sellerId", seller.toString());
            data.put("orderType", type);
            if (lot != null) {
                data.put("quarantineLotId", lot.toString());
            }
            if (warehouse != null) {
                data.put("warehouseId", warehouse.toString());
            }
            data.putAll(payload);
            Map<String, Object> envelope = new LinkedHashMap<>();
            envelope.put("specversion", "1.0");
            envelope.put("id", UUID.randomUUID().toString());
            envelope.put("source", "/fulfillment-service");
            envelope.put("type", "fulfillment." + name + ".v1");
            envelope.put("subject", id.toString());
            envelope.put("time", clock.toString());
            envelope.put("sellerid", seller.toString());
            envelope.put("data", data);
            return json.writeValueAsString(envelope);
        }

        String ready() {
            var serialized = Map.of("productId", product.toString(), "sku", "SKU-1", "locationId",
                    UUID.randomUUID().toString(), "locationCode", "A-01-01", "quantity", 2, "units",
                    List.of(Map.of("unitId", UUID.randomUUID().toString(), "barcode", "IU-1"),
                            Map.of("unitId", UUID.randomUUID().toString(), "barcode", "IU-2")));
            var counted = Map.of("productId", UUID.randomUUID().toString(), "sku", "SKU-2", "locationId",
                    UUID.randomUUID().toString(), "locationCode", "A-01-02", "quantity", 5, "units", List.of());
            return event("FulfillmentOrderReadyForPicking", Map.of("pickList", List.of(serialized, counted),
                    "readyAt", "2026-03-01T08:00:00.000Z"));
        }

        String picked(String user) {
            return event("FulfillmentOrderPicked", Map.of("picked", List.of(Map.of("productId", product.toString(),
                            "locationId", UUID.randomUUID().toString(), "quantity", 2, "unitIds", List.of())),
                    "pickedByUserId", user, "pickedAt", "2026-03-02T09:00:00.000Z"));
        }

        String packed(String user) {
            return event("FulfillmentOrderPacked", Map.of("unitIds", List.of(), "parcel",
                    Map.of("weightGrams", 500, "lengthMm", 100, "widthMm", 100, "heightMm", 50),
                    "attachmentIds", List.of(), "packedByUserId", user, "packedAt", "2026-03-02T10:00:00.000Z"));
        }

        String cancelled(String previousStatus, Map<String, Object> reason) {
            Map<String, Object> payload = new LinkedHashMap<>(reason);
            payload.put("previousStatus", previousStatus);
            payload.put("cancelledByUserId", UUID.randomUUID().toString());
            payload.put("cancelledAt", "2026-03-02T12:00:00.000Z");
            return event("FulfillmentOrderCancelled", payload);
        }

        UUID task(String taskType) {
            return jdbc.sql("SELECT id FROM task WHERE source_id = ? AND type = ?").params(id, taskType)
                    .query(UUID.class).single();
        }

        /** "TYPE:STATUS" of every task of the order. */
        List<String> tasks() {
            return jdbc.sql("SELECT type || ':' || status FROM task WHERE source_id = ? ORDER BY created_at, id")
                    .param(id).query(String.class).list();
        }

        String contextStatus() {
            return jdbc.sql("SELECT source_status FROM task_source_context WHERE source_id = ?").param(id)
                    .query(String.class).single();
        }

        JsonNode context(String column) {
            return json.readTree(jdbc.sql("SELECT " + column + "::text FROM task_source_context WHERE source_id = ?")
                    .param(id).query(String.class).single());
        }
    }

    private String column(UUID task, String column) {
        return jdbc.sql("SELECT " + column + "::text FROM task WHERE id = ?").param(task)
                .query((rs, i) -> Optional.ofNullable(rs.getString(1))).single().orElse(null);
    }

    private void markStarted(UUID task, UUID worker) {
        jdbc.sql("UPDATE task SET status = 'IN_PROGRESS', assignee_staff_member_id = :w, assigned_at = now(), "
                        + "started_at = now(), started_by_staff_member_id = :w WHERE id = :id")
                .param("w", worker).param("id", task).update();
    }

    private Callable<Void> handling(String event) {
        return () -> {
            listener.onMessage(event);
            return null;
        };
    }

    @Test
    void ac023_1to3and5_wholeFlowOverKafka_withActorsContextAndEvents() {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        var order = new Order(warehouse);
        UUID picker = UUID.randomUUID();
        UUID packer = UUID.randomUUID();
        String ready = order.ready();

        kafka.send(TOPIC, order.id.toString(), order.event("FulfillmentOrderCreated", Map.of()));
        kafka.send(TOPIC, order.id.toString(), ready);
        kafka.send(TOPIC, order.id.toString(), ready); // redelivery
        String picked = order.picked(picker.toString());
        kafka.send(TOPIC, order.id.toString(), picked);
        kafka.send(TOPIC, order.id.toString(), picked);
        String packed = order.packed(packer.toString());
        kafka.send(TOPIC, order.id.toString(), packed);
        kafka.send(TOPIC, order.id.toString(), packed);
        kafka.send(TOPIC, order.id.toString(), order.event("FulfillmentOrderShipped", Map.of())); // A5
        await().atMost(Duration.ofSeconds(30)).until(() -> order.tasks()
                .equals(List.of("PICKING:COMPLETED", "PACKING:COMPLETED")));

        UUID picking = order.task("PICKING");
        assertThat(column(picking, "source_number")).isEqualTo("FO-000007");
        assertThat(column(picking, "warehouse_id")).isEqualTo(warehouse.toString());
        assertThat(column(picking, "seller_id")).isEqualTo(order.seller.toString());
        assertThat(column(picking, "assignee_staff_member_id")).isEqualTo(worker.toString());
        assertThat(column(picking, "completed_by_user_id")).isEqualTo(picker.toString());
        assertThat(column(order.task("PACKING"), "completed_by_user_id")).isEqualTo(packer.toString());
        assertThat(typesOf(picking)).containsExactly("TaskCreated", "TaskCompleted");
        assertThat(typesOf(order.task("PACKING"))).containsExactly("TaskCreated", "TaskCompleted");
        JsonNode completed = eventsOf(picking).getLast().path("data");
        assertThat(completed.path("sourceType").asString()).isEqualTo("FULFILLMENT_ORDER");
        assertThat(completed.path("completedAt").asString()).isEqualTo("2026-03-02T09:00:00.000Z");

        assertThat(order.contextStatus()).isEqualTo("PACKED");
        assertThat(order.context("attributes").path("orderType").asString()).isEqualTo("STANDARD");
        assertThat(order.context("attributes").has("quarantineLotId")).isFalse();
        JsonNode lines = order.context("lines");
        assertThat(lines.size()).isEqualTo(2);
        assertThat(lines.get(0).path("sku").asString()).isEqualTo("SKU-1");
        assertThat(lines.get(0).path("locationCode").asString()).isEqualTo("A-01-01");
        assertThat(lines.get(0).path("quantity").asInt()).isEqualTo(2);
        assertThat(lines.get(0).path("unitCount").asInt()).isEqualTo(2);
        assertThat(lines.get(0).has("units")).isFalse();
        assertThat(lines.get(1).has("unitCount")).isFalse();
    }

    @Test
    void a3_returnToSellerOrdersAreHandledAlike_andNameTheLot() {
        UUID lot = UUID.randomUUID();
        var order = new Order(warehouse(), "RETURN_TO_SELLER", lot);

        listener.onMessage(order.ready());
        listener.onMessage(order.picked(UUID.randomUUID().toString()));

        assertThat(order.tasks()).containsExactly("PICKING:COMPLETED", "PACKING:UNASSIGNED");
        assertThat(column(order.task("PACKING"), "source_number")).isEqualTo("RS-000007");
        assertThat(order.context("attributes").path("orderType").asString()).isEqualTo("RETURN_TO_SELLER");
        assertThat(order.context("attributes").path("quarantineLotId").asString()).isEqualTo(lot.toString());
    }

    @Test
    void ac023_4_cancellationCancelsAStartedPicking_withTheReasonCodeOrTheSellersText() {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        var byStaff = new Order(warehouse);
        var bySeller = new Order(warehouse);
        listener.onMessage(byStaff.ready());
        listener.onMessage(bySeller.ready());
        markStarted(byStaff.task("PICKING"), worker);

        listener.onMessage(byStaff.cancelled("PICKING", Map.of("reasonCode", "ITEM_NOT_FOUND")));
        listener.onMessage(bySeller.cancelled("READY_FOR_PICKING", Map.of("reason", "Sold out elsewhere")));

        assertThat(byStaff.tasks()).containsExactly("PICKING:CANCELLED");
        assertThat(column(byStaff.task("PICKING"), "cancel_reason")).isEqualTo("ITEM_NOT_FOUND");
        assertThat(column(bySeller.task("PICKING"), "cancel_reason")).isEqualTo("Sold out elsewhere");
        var data = eventsOf(byStaff.task("PICKING")).getLast().path("data");
        assertThat(data.path("reason").asString()).isEqualTo("ITEM_NOT_FOUND");
        assertThat(data.path("cancelledAt").asString()).isEqualTo("2026-03-02T12:00:00.000Z");
        assertThat(byStaff.contextStatus()).isEqualTo("CANCELLED");

        // E2: results for a cancelled task change nothing and open nothing
        listener.onMessage(byStaff.picked(UUID.randomUUID().toString()));
        listener.onMessage(byStaff.packed(UUID.randomUUID().toString()));
        assertThat(byStaff.tasks()).containsExactly("PICKING:CANCELLED");
        assertThat(typesOf(byStaff.task("PICKING"))).containsExactly("TaskCreated", "TaskCancelled");
    }

    @Test
    void a1_cancellationOfAnOrderWithoutAWarehouse_changesNothing() {
        warehouse();
        var onHold = new Order(null);

        listener.onMessage(onHold.cancelled("ON_HOLD", Map.of()));
        listener.onMessage(onHold.cancelled("AWAITING_RESERVATION", Map.of()));

        assertThat(onHold.tasks()).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM task_source_context").query(Integer.class).single()).isZero();
    }

    @Test
    void outOfOrder_cancelledBeforeReadyForPicking_createsNoTaskLater() {
        var order = new Order(warehouse());
        String ready = order.ready();

        listener.onMessage(order.cancelled("READY_FOR_PICKING", Map.of()));
        listener.onMessage(ready);

        assertThat(order.tasks()).isEmpty();
        assertThat(order.contextStatus()).isEqualTo("CANCELLED");
    }

    @Test
    void outOfOrder_pickedBeforeReadyForPicking_opensOnlyPacking_andTheLateEventAddsTheLines() {
        var order = new Order(warehouse());
        String ready = order.ready();

        listener.onMessage(order.picked(UUID.randomUUID().toString()));
        assertThat(order.tasks()).containsExactly("PACKING:UNASSIGNED");
        listener.onMessage(ready);

        assertThat(order.tasks()).containsExactly("PACKING:UNASSIGNED");
        assertThat(order.contextStatus()).isEqualTo("PICKED");
        assertThat(order.context("lines").size()).isEqualTo(2);
    }

    @Test
    void outOfOrder_packedBeforePicked_opensNoPacking_andTheLatePickClosesThePicking() {
        var order = new Order(warehouse());
        listener.onMessage(order.ready());
        String picked = order.picked(UUID.randomUUID().toString());

        listener.onMessage(order.packed(UUID.randomUUID().toString()));
        listener.onMessage(picked);

        assertThat(order.tasks()).containsExactly("PICKING:COMPLETED");
        assertThat(order.contextStatus()).isEqualTo("PACKED");
    }

    @Test
    void anInactiveWarehouse_tasksAreStillOpenedAndClosed_butNotAssigned() {
        UUID warehouse = warehouse("UTC", false);
        worker(warehouse);
        var order = new Order(warehouse);

        listener.onMessage(order.ready());
        listener.onMessage(order.picked(UUID.randomUUID().toString()));

        assertThat(order.tasks()).containsExactly("PICKING:COMPLETED", "PACKING:UNASSIGNED");
    }

    @Test
    void ac023_5_aSecondReadyEventWithAnotherId_createsNoSecondTask() {
        var order = new Order(warehouse());

        listener.onMessage(order.ready());
        listener.onMessage(order.ready());

        assertThat(order.tasks()).containsExactly("PICKING:UNASSIGNED");
    }

    @Test
    void cancellationWhileThePickingIsBeingCreated_waitsAndCancelsIt() throws Exception {
        UUID warehouse = warehouse();
        worker(warehouse);
        var order = new Order(warehouse);
        String ready = order.ready();
        String cancelled = order.cancelled("READY_FOR_PICKING", Map.of());

        overlap(holdDecisionLock(), List.of(handling(ready), handling(cancelled)));

        assertThat(order.tasks()).containsExactly("PICKING:CANCELLED");
        assertThat(typesOf(order.task("PICKING"))).containsExactly("TaskCreated", "TaskCancelled");
    }

    @Test
    void noRecipientDataReachesATask() {
        var order = new Order(warehouse());
        var data = json.readTree(order.ready()).path("data");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("pickList", data.path("pickList"));
        payload.put("recipient", Map.of("name", "Jane Buyer", "phone", "+1 555 0100"));

        listener.onMessage(order.event("FulfillmentOrderReadyForPicking", payload));

        assertThat(jdbc.sql("""
                        SELECT concat(c.attributes::text, c.lines::text, o.payload::text)
                        FROM task_source_context c, outbox_event o
                        WHERE c.source_id = ? AND o.payload::text LIKE ?""")
                .params(order.id, "%" + order.id + "%").query(String.class).list())
                .isNotEmpty()
                .noneMatch(row -> row.contains("Jane Buyer") || row.contains("555 0100"));
    }

    @Test
    void tl9_brokenPayloadsUnknownValuesAndUnknownWarehousesAreNotRetried() {
        var order = new Order(warehouse());
        List<String> bad = List.of(
                new Order(UUID.randomUUID()).ready(),
                new Order(order.warehouse, "GIFT", null).ready(),
                order.event("FulfillmentOrderReadyForPicking", Map.of()),
                order.event("FulfillmentOrderPicked", Map.of()),
                order.event("FulfillmentOrderPacked", Map.of()),
                order.event("FulfillmentOrderCancelled", Map.of()),
                order.picked("not-a-user"));

        bad.forEach(event -> assertThatThrownBy(() -> listener.onMessage(event))
                .isInstanceOf(NonRetryableEventException.class));
        assertThat(jdbc.sql("SELECT count(*) FROM task_source_context").query(Integer.class).single()).isZero();

        try (var consumer = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            var unknownType = new Order(order.warehouse, "GIFT", null);
            kafka.send(TOPIC, unknownType.id.toString(), unknownType.ready());
            await().atMost(Duration.ofSeconds(30)).until(() -> KafkaTestSupport
                    .poll(consumer, 1, Duration.ofSeconds(1)).stream()
                    .anyMatch(r -> r.value().contains(unknownType.id.toString())));
        }
    }
}
