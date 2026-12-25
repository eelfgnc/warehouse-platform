package com.wfp.activity.notification;

import com.wfp.activity.common.inbox.IdempotentConsumer;
import com.wfp.activity.common.inbox.IncomingEvent;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code warehouse.task.events} (UC-ACTIVITY-005): the new assignee learns of a task, the managers of its warehouse
 * learn of a task without a worker. The previous assignee is not notified (BR-1, TL-20). The record names only what
 * is used, so the reason of a reassignment (which can be an absence) cannot reach a text.
 */
@Component
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class TaskNotificationListener {

    static final String TOPIC = "warehouse.task.events";
    static final String CREATED = "warehouse.TaskCreated.v1";
    static final String ASSIGNED = "warehouse.TaskAssigned.v1";
    static final String UNASSIGNED = "warehouse.TaskUnassigned.v1";

    private final EventNotifications notifications;
    private final IdempotentConsumer inbox;
    private final NotificationTexts texts;

    @KafkaListener(topics = TOPIC)
    void onMessage(String json) {
        notifications.consumeAll(TOPIC, json, this::drafts);
    }

    /** Empty for the other task events; an empty list for a new task that gives nobody anything to do (E1). */
    Optional<List<NotificationDraft>> drafts(IncomingEvent event) {
        return switch (event.type()) {
            case CREATED -> Optional.of(created(event, inbox.data(event, TaskData.class)));
            case ASSIGNED -> Optional.of(List.of(assigned(inbox.data(event, TaskData.class))));
            case UNASSIGNED -> Optional.of(List.of(unassigned(inbox.data(event, TaskData.class))));
            default -> Optional.empty();
        };
    }

    private List<NotificationDraft> created(IncomingEvent event, TaskData data) {
        if (data.assigneeUserId() != null) {
            return List.of(draft(NotificationType.TASK_ASSIGNED, Audience.user(data.assigneeUserId()), data,
                    data.createdAt(), "createdAt"));
        }
        if (data.status() == TaskStatus.UNASSIGNED) {
            return List.of(draft(NotificationType.TASK_WITHOUT_WORKER,
                    Audience.warehouseManagers(data.warehouseId()), data, data.createdAt(), "createdAt"));
        }
        log.warn("Event {}: task {} has neither an assignee user nor status UNASSIGNED; nobody is notified",
                event.id(), data.taskId());
        return List.of();
    }

    /** Without a user there is nobody to tell: a mapping error, as only active members with a login are assigned. */
    private NotificationDraft assigned(TaskData data) {
        return draft(NotificationType.TASK_ASSIGNED,
                Audience.user(Payload.required(data.assigneeUserId(), "assigneeUserId")), data, data.assignedAt(),
                "assignedAt");
    }

    private NotificationDraft unassigned(TaskData data) {
        return draft(NotificationType.TASK_WITHOUT_WORKER, Audience.warehouseManagers(data.warehouseId()), data,
                data.occurredAt(), "occurredAt");
    }

    private NotificationDraft draft(NotificationType type, Audience audience, TaskData data, String time,
                                    String timeField) {
        return new NotificationDraft(type, audience, data.taskId(), Payload.instant(time, timeField),
                Map.of("taskType", texts.label("task." + data.taskType()), "sourceNumber", data.sourceNumber()));
    }

    /** An unknown task type or status is a mapping error (TL-9). */
    enum TaskType { RECEIVING, INSPECTION, PUT_AWAY, PICKING, PACKING, DISPOSAL }

    enum TaskStatus { UNASSIGNED, ASSIGNED, IN_PROGRESS, COMPLETED, CANCELLED }

    record TaskData(UUID taskId, UUID warehouseId, TaskType taskType, String sourceNumber, UUID assigneeUserId,
                    TaskStatus status, String createdAt, String assignedAt, String occurredAt) {
        TaskData {
            Payload.required(taskId, "taskId");
            Payload.required(warehouseId, "warehouseId");
            Payload.required(taskType, "taskType");
            Payload.text(sourceNumber, "sourceNumber");
        }
    }
}
