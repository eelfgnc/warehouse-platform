package com.wfp.warehouse.task;

import com.wfp.warehouse.common.outbox.OutboundEvent;
import com.wfp.warehouse.common.outbox.OutboxPublisher;
import com.wfp.warehouse.common.util.Timestamps;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The task events of architecture/services/events.md, written to the outbox in the caller's transaction. */
@Component
@RequiredArgsConstructor
class TaskEvents {

    static final String TOPIC = "warehouse.task.events";
    static final String SYSTEM_ACTOR = "system:warehouse-service";

    private final OutboxPublisher outbox;
    private final AssignmentRepository staff;

    void created(Task task) {
        Map<String, Object> data = common(task);
        data.put("createdAt", Timestamps.format(task.getCreatedAt()));
        publish("warehouse.TaskCreated.v1", task, data);
    }

    /** An automatic (re)assignment. */
    void assigned(Task task, UUID previousStaffMemberId, AssignmentReason reason) {
        assigned(task, previousStaffMemberId, reason, SYSTEM_ACTOR);
    }

    void assignedManually(Task task, UUID previousStaffMemberId, UUID byUserId) {
        assigned(task, previousStaffMemberId, AssignmentReason.MANUAL, byUserId.toString());
    }

    private void assigned(Task task, UUID previousStaffMemberId, AssignmentReason reason, String assignedBy) {
        Map<String, Object> data = common(task);
        putUser(data, "previousAssigneeUserId", previousStaffMemberId);
        data.put("assignedByUserId", assignedBy);
        data.put("reason", reason.name());
        data.put("assignedAt", Timestamps.format(task.getAssignedAt()));
        publish("warehouse.TaskAssigned.v1", task, data);
    }

    void started(Task task, UUID startedByUserId) {
        Map<String, Object> data = common(task);
        data.put("startedByUserId", startedByUserId.toString());
        data.put("startedAt", Timestamps.format(task.getStartedAt()));
        publish("warehouse.TaskStarted.v1", task, data);
    }

    void unassigned(Task task, UUID previousStaffMemberId, Instant occurredAt) {
        Map<String, Object> data = common(task);
        putUser(data, "previousAssigneeUserId", previousStaffMemberId);
        data.put("reason", "NO_AVAILABLE_WORKER");
        data.put("occurredAt", Timestamps.format(occurredAt));
        publish("warehouse.TaskUnassigned.v1", task, data);
    }

    /** {@code completedBy} is the actor as the result event names it (a user ID or {@code system:...}), or null. */
    void completed(Task task, String completedBy) {
        Map<String, Object> data = common(task);
        if (completedBy != null) {
            data.put("completedByUserId", completedBy);
        }
        data.put("completedAt", Timestamps.format(task.getCompletedAt()));
        publish("warehouse.TaskCompleted.v1", task, data);
    }

    void cancelled(Task task) {
        Map<String, Object> data = common(task);
        if (task.getCancelReason() != null) {
            data.put("reason", task.getCancelReason());
        }
        data.put("cancelledAt", Timestamps.format(task.getCancelledAt()));
        publish("warehouse.TaskCancelled.v1", task, data);
    }

    private Map<String, Object> common(Task task) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("taskId", task.getId().toString());
        data.put("taskType", task.getType().name());
        data.put("warehouseId", task.getWarehouseId().toString());
        data.put("sellerId", task.getSellerId().toString());
        data.put("sourceType", task.getSourceType().name());
        data.put("sourceId", task.getSourceId().toString());
        data.put("sourceNumber", task.getSourceNumber());
        data.put("status", task.getStatus().name());
        if (task.getAssigneeStaffMemberId() != null) {
            data.put("assigneeStaffMemberId", task.getAssigneeStaffMemberId().toString());
            putUser(data, "assigneeUserId", task.getAssigneeStaffMemberId());
        }
        return data;
    }

    private void putUser(Map<String, Object> data, String field, UUID staffMemberId) {
        if (staffMemberId != null) {
            staff.userIdOf(staffMemberId).ifPresent(userId -> data.put(field, userId.toString()));
        }
    }

    private void publish(String type, Task task, Map<String, Object> data) {
        String id = task.getId().toString();
        outbox.publish(new OutboundEvent(TOPIC, id, type, id, task.getSellerId(), data));
    }
}
