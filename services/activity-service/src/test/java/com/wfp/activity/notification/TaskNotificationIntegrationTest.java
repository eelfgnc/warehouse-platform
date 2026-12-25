package com.wfp.activity.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.activity.common.security.Roles;
import com.wfp.activity.notification.NotificationEvents.Event;
import com.wfp.activity.support.DeliveryCounter;
import com.wfp.activity.support.IntegrationTestBase;
import com.wfp.activity.support.KafkaTestSupport;
import com.wfp.activity.support.TestTokens;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** UC-ACTIVITY-005 end to end: {@code warehouse.task.events} to what each user can read. */
class TaskNotificationIntegrationTest extends IntegrationTestBase {

    private static final String TOPIC = "warehouse.task.events";

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;
    @Autowired DeliveryCounter deliveries;

    @BeforeEach
    void emptyTables() {
        jdbc.sql("DELETE FROM notification").update();
    }

    private UUID send(Event event) {
        UUID id = UUID.randomUUID();
        send(event, id);
        return id;
    }

    private void send(Event event, UUID id) {
        kafka.send(event.topic(), TaskEvents.TASK.toString(), event.json(id));
    }

    private long notifications(UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM notification WHERE source_event_id = ?").param(eventId)
                .query(Long.class).single();
    }

    private long inboxRows(UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM processed_event WHERE event_id = ?").param(eventId)
                .query(Long.class).single();
    }

    /** The topic has one partition: once a later event is processed, the earlier ones are too. */
    private void processed(UUID eventId) {
        await().atMost(Duration.ofSeconds(60)).until(() -> inboxRows(eventId) == 1);
    }

    private ResultActions list(UUID user, String role, UUID... warehouseIds) throws Exception {
        String token = TestTokens.token(user.toString(), List.of(role), null,
                List.of(warehouseIds).stream().map(UUID::toString).toList());
        return mvc.perform(get("/api/v1/notifications").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
    }

    /** UC-ACTIVITY-005 AC1, AC4, BR-1, TL-20: each assignee sees their own, also after the task has moved on. */
    @Test
    void uc005_ac1_ac4_tl20_onlyTheAssigneeOfEachEventIsNotified() throws Exception {
        UUID created = send(TaskEvents.created(TaskEvents.WORKER));
        UUID moved = send(TaskEvents.assigned(TaskEvents.OTHER_WORKER, TaskEvents.WORKER,
                "system:warehouse-service", "ABSENCE"));
        processed(moved);

        assertThat(notifications(created)).isEqualTo(1);
        assertThat(notifications(moved)).isEqualTo(1);
        list(TaskEvents.WORKER, Roles.WAREHOUSE_WORKER, TaskEvents.WAREHOUSE_A)
                .andExpect(jsonPath("$.content[*].type", contains("TASK_ASSIGNED")))
                .andExpect(jsonPath("$.content[0].occurredAt").value("2026-12-24T09:00:00.000Z"));
        list(TaskEvents.OTHER_WORKER, Roles.WAREHOUSE_WORKER, TaskEvents.WAREHOUSE_A)
                .andExpect(jsonPath("$.content[*].type", contains("TASK_ASSIGNED")))
                .andExpect(jsonPath("$.content[0].linkResourceType").value("TASK"))
                .andExpect(jsonPath("$.content[0].linkResourceId").value(TaskEvents.TASK.toString()));
        list(UUID.randomUUID(), Roles.WAREHOUSE_MANAGER, TaskEvents.WAREHOUSE_A)
                .andExpect(jsonPath("$.content", empty()));
    }

    /** UC-ACTIVITY-005 AC2, AC3, BR-2: managers by the warehouses in their token. */
    @Test
    void uc005_ac2_ac3_managersOfTheWarehouseSeeATaskWithoutWorker() throws Exception {
        UUID warehouseB = UUID.randomUUID();
        UUID created = send(TaskEvents.created(null));
        UUID unassigned = send(TaskEvents.unassigned(TaskEvents.WORKER));
        processed(unassigned);

        assertThat(notifications(created)).isEqualTo(1);
        assertThat(notifications(unassigned)).isEqualTo(1);
        for (UUID[] warehouses : List.of(new UUID[] {TaskEvents.WAREHOUSE_A},
                new UUID[] {warehouseB, TaskEvents.WAREHOUSE_A})) {
            list(UUID.randomUUID(), Roles.WAREHOUSE_MANAGER, warehouses).andExpect(
                    jsonPath("$.content[*].type", contains("TASK_WITHOUT_WORKER", "TASK_WITHOUT_WORKER")));
        }
        list(UUID.randomUUID(), Roles.WAREHOUSE_MANAGER, warehouseB).andExpect(jsonPath("$.content", empty()));
        list(TaskEvents.WORKER, Roles.WAREHOUSE_WORKER, TaskEvents.WAREHOUSE_A)
                .andExpect(jsonPath("$.content", empty()));
    }

    /** UC-ACTIVITY-005 AC5: no notification and no inbox row. */
    @Test
    void uc005_ac5_aStartedTaskNotifiesNobody() {
        UUID started = send(TaskEvents.started(TaskEvents.WORKER));
        processed(send(TaskEvents.created(null)));

        assertThat(notifications(started)).isZero();
        assertThat(inboxRows(started)).isZero();
    }

    /** UC-ACTIVITY-005 AC6, BR-4: once per event, also after the inbox row has been purged. */
    @Test
    void uc005_ac6_theSameEventTwiceCreatesOneNotification() {
        Event event = TaskEvents.created(TaskEvents.WORKER);
        UUID id = send(event);
        send(event, id);
        processed(send(TaskEvents.created(null)));
        assertThat(notifications(id)).isEqualTo(1);

        jdbc.sql("DELETE FROM processed_event WHERE event_id = ?").param(id).update();
        send(event, id);
        processed(id);
        assertThat(notifications(id)).isEqualTo(1);
    }

    /** UC-ACTIVITY-005 E1 and E2: recorded without a notification, or dead-lettered without retries. */
    @Test
    void uc005_e1_e2_unusableEvents() {
        Event created = TaskEvents.created(TaskEvents.WORKER);
        UUID nobody = send(created.with("\"assigneeUserId\":\"" + TaskEvents.WORKER + "\",", ""));
        processed(nobody);
        assertThat(notifications(nobody)).isZero();

        UUID unusable = UUID.randomUUID();
        String withoutTask = created.with("\"taskId\":\"" + TaskEvents.TASK + "\",", "").json(unusable);
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            kafka.send(TOPIC, "k", withoutTask);
            var values = new ArrayList<String>();
            await().atMost(Duration.ofSeconds(60)).until(() -> {
                KafkaTestSupport.poll(dlt, 1, Duration.ofSeconds(2)).stream()
                        .map(ConsumerRecord::value).forEach(values::add);
                return values.contains(withoutTask);
            });
        }
        assertThat(deliveries.of(withoutTask)).isEqualTo(1);
        assertThat(inboxRows(unusable)).isZero();
    }

    /** UC-ACTIVITY-005 E3: a database error is retried, then dead-lettered, and leaves no inbox row. */
    @Test
    void uc005_e3_aDatabaseErrorIsRetriedThenDeadLettered() {
        executeAsOwner("""
                CREATE OR REPLACE FUNCTION fail_task_notification() RETURNS trigger LANGUAGE plpgsql AS
                $$ BEGIN RAISE EXCEPTION 'injected failure'; END $$;
                CREATE TRIGGER trg_fail_task_notification BEFORE INSERT ON notification
                    FOR EACH ROW WHEN (NEW.type = 'TASK_ASSIGNED') EXECUTE FUNCTION fail_task_notification()""");
        UUID id = UUID.randomUUID();
        String json = TaskEvents.created(TaskEvents.WORKER).json(id);
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            kafka.send(TOPIC, "k", json);
            var values = new ArrayList<String>();
            await().atMost(Duration.ofSeconds(60)).until(() -> {
                KafkaTestSupport.poll(dlt, 1, Duration.ofSeconds(2)).stream()
                        .map(ConsumerRecord::value).forEach(values::add);
                return values.contains(json);
            });
        } finally {
            executeAsOwner("""
                    DROP TRIGGER trg_fail_task_notification ON notification;
                    DROP FUNCTION fail_task_notification()""");
        }
        assertThat(deliveries.of(json)).isEqualTo(3);
        assertThat(inboxRows(id)).isZero();
    }
}
