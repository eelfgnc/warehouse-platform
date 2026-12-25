package com.wfp.activity.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.activity.common.inbox.IdempotentConsumer;
import com.wfp.activity.common.inbox.IncomingEvent;
import com.wfp.activity.common.inbox.NonRetryableEventException;
import com.wfp.activity.notification.NotificationEvents.Event;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** UC-ACTIVITY-005: which task event notifies whom with which text. No Spring, Kafka or database. */
class TaskNotificationDraftTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final NotificationTexts TEXTS = new NotificationTexts();
    private static final TaskNotificationListener LISTENER =
            new TaskNotificationListener(null, new IdempotentConsumer(null, JSON), TEXTS);

    private static Optional<List<NotificationDraft>> drafts(Event event) {
        return LISTENER.drafts(new IncomingEvent(UUID.randomUUID(), event.type(), "/test", null, null, null,
                JSON.readTree(event.data())));
    }

    private static NotificationDraft draft(Event event) {
        List<NotificationDraft> drafts = drafts(event).orElseThrow();
        assertThat(drafts).hasSize(1);
        return drafts.getFirst();
    }

    /** UC-ACTIVITY-005 AC1, BR-3: the assignee, with task type and source number. */
    @Test
    void uc005_ac1_aNewAssignedTaskNotifiesItsAssignee() {
        NotificationDraft draft = draft(TaskEvents.created(TaskEvents.WORKER));

        assertThat(draft.type()).isEqualTo(NotificationType.TASK_ASSIGNED);
        assertThat(draft.audience()).isEqualTo(Audience.user(TaskEvents.WORKER));
        assertThat(draft.linkId()).isEqualTo(TaskEvents.TASK);
        assertThat(draft.occurredAt()).isEqualTo(Instant.parse("2026-12-24T09:00:00Z"));
        assertThat(TEXTS.title(draft)).isEqualTo("Task assigned to you");
        assertThat(TEXTS.body(draft)).isEqualTo("Picking task for FO-00000123 is assigned to you.");
    }

    /** UC-ACTIVITY-005 AC2, AC3: the managers of the task's warehouse. */
    @Test
    void uc005_ac2_ac3_aTaskWithoutWorkerNotifiesTheManagersOfItsWarehouse() {
        for (Event event : List.of(TaskEvents.created(null), TaskEvents.unassigned(TaskEvents.WORKER))) {
            NotificationDraft draft = draft(event);

            assertThat(draft.type()).isEqualTo(NotificationType.TASK_WITHOUT_WORKER);
            assertThat(draft.audience()).isEqualTo(Audience.warehouseManagers(TaskEvents.WAREHOUSE_A));
            assertThat(TEXTS.title(draft)).isEqualTo("Task without worker");
            assertThat(TEXTS.body(draft))
                    .isEqualTo("No worker is available. Picking task for FO-00000123 has no assignee.");
        }
    }

    /**
     * UC-ACTIVITY-005 AC4, BR-1, TL-20, A1: only the new assignee, also when they assigned it to themself. Every
     * reason gives the same text, so an absence is not revealed.
     */
    @ParameterizedTest
    @ValueSource(strings = {"MANUAL", "START_OF_DAY", "ABSENCE", "ASSIGNEE_DEACTIVATED", "MEMBERSHIP_CHANGED",
            "WORKER_AVAILABLE", "A_LATER_REASON"})
    void uc005_ac4_aReassignmentNotifiesOnlyTheNewAssignee(String reason) {
        NotificationDraft draft = draft(TaskEvents.assigned(TaskEvents.OTHER_WORKER, TaskEvents.WORKER,
                TaskEvents.OTHER_WORKER.toString(), reason));

        assertThat(draft.audience()).isEqualTo(Audience.user(TaskEvents.OTHER_WORKER));
        assertThat(TEXTS.body(draft)).isEqualTo("Picking task for FO-00000123 is assigned to you.");
    }

    @ParameterizedTest
    @CsvSource({"RECEIVING,Receiving", "INSPECTION,Inspection", "PUT_AWAY,Put away", "PICKING,Picking",
            "PACKING,Packing", "DISPOSAL,Disposal"})
    void uc005_everyTaskTypeHasItsLabel(String type, String label) {
        NotificationDraft draft = draft(TaskEvents.created(TaskEvents.WORKER).with("PICKING", type));

        assertThat(TEXTS.body(draft)).startsWith(label + " task for ");
    }

    /** UC-ACTIVITY-005 AC5: the other task events are ignored (no inbox row). */
    @Test
    void uc005_ac5_otherTaskEventsAreIgnored() {
        assertThat(drafts(TaskEvents.started(TaskEvents.WORKER))).isEmpty();
        for (String type : List.of("warehouse.TaskCompleted.v1", "warehouse.TaskCancelled.v1")) {
            assertThat(drafts(new Event("warehouse.task.events", type, "{}"))).isEmpty();
        }
    }

    /** UC-ACTIVITY-005 E1: recorded, nobody notified (for example an assignee without a user ID). */
    @Test
    void uc005_e1_aNewTaskWithoutAssigneeUserThatIsNotUnassignedNotifiesNobody() {
        Event event = TaskEvents.created(TaskEvents.WORKER)
                .with("\"assigneeUserId\":\"" + TaskEvents.WORKER + "\",", "");

        assertThat(drafts(event)).contains(List.of());
    }

    /** UC-ACTIVITY-005 E2, TL-9. */
    @ParameterizedTest
    @ValueSource(strings = {"taskId", "warehouseId", "taskType", "sourceNumber", "createdAt"})
    void uc005_e2_aMissingFieldIsNotRetryable(String field) {
        Event event = TaskEvents.created(null).with("\"" + field + "\"", "\"other\"");

        assertThatThrownBy(() -> drafts(event)).isInstanceOf(NonRetryableEventException.class);
    }

    @Test
    void uc005_e2_impossibleValuesAreNotRetryable() {
        Event withoutUser = TaskEvents.assigned(TaskEvents.WORKER, null, "system:warehouse-service", "MANUAL")
                .with("\"assigneeUserId\":\"" + TaskEvents.WORKER + "\",", "");
        Event unknownType = TaskEvents.created(null).with("PICKING", "COUNTING");

        assertThatThrownBy(() -> drafts(withoutUser)).isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> drafts(unknownType)).isInstanceOf(NonRetryableEventException.class);
    }
}
