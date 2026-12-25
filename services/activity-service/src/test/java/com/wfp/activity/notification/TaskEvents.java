package com.wfp.activity.notification;

import java.util.UUID;

/**
 * The task events as warehouse-service writes them (its {@code TaskEvents}: common fields plus those of the type).
 */
final class TaskEvents {

    static final UUID TASK = NotificationEvents.RESOURCE;
    static final UUID WAREHOUSE_A = UUID.fromString(NotificationEvents.WAREHOUSE_ID);
    static final UUID WORKER = UUID.fromString("0198c3a0-0000-7000-8000-0000000000f1");
    static final UUID OTHER_WORKER = UUID.fromString("0198c3a0-0000-7000-8000-0000000000f2");

    private TaskEvents() {
    }

    static NotificationEvents.Event created(UUID assigneeUserId) {
        return event("warehouse.TaskCreated.v1", assigneeUserId == null ? "UNASSIGNED" : "ASSIGNED",
                assigneeUserId, "\"createdAt\":\"2026-12-24T09:00:00.000Z\"");
    }

    static NotificationEvents.Event assigned(UUID assigneeUserId, UUID previousUserId, String assignedBy,
                                             String reason) {
        String previous = previousUserId == null ? ""
                : "\"previousAssigneeUserId\":\"" + previousUserId + "\",";
        return event("warehouse.TaskAssigned.v1", "ASSIGNED", assigneeUserId, previous
                + "\"assignedByUserId\":\"" + assignedBy + "\",\"reason\":\"" + reason
                + "\",\"assignedAt\":\"2026-12-24T09:05:00.000Z\"");
    }

    static NotificationEvents.Event unassigned(UUID previousUserId) {
        return event("warehouse.TaskUnassigned.v1", "UNASSIGNED", null, "\"previousAssigneeUserId\":\""
                + previousUserId + "\",\"reason\":\"NO_AVAILABLE_WORKER\",\"occurredAt\":\"2026-12-24T09:10:00.000Z\"");
    }

    static NotificationEvents.Event started(UUID assigneeUserId) {
        return event("warehouse.TaskStarted.v1", "IN_PROGRESS", assigneeUserId, "\"startedByUserId\":\""
                + assigneeUserId + "\",\"startedAt\":\"2026-12-24T09:15:00.000Z\"");
    }

    private static NotificationEvents.Event event(String type, String status, UUID assigneeUserId, String more) {
        String assignee = assigneeUserId == null ? ""
                : "\"assigneeStaffMemberId\":\"0198c3a0-0000-7000-8000-0000000000d1\",\"assigneeUserId\":\""
                        + assigneeUserId + "\",";
        return new NotificationEvents.Event("warehouse.task.events", type, """
                {"taskId":"%s","taskType":"PICKING","warehouseId":"%s","sellerId":"%s",\
                "sourceType":"FULFILLMENT_ORDER","sourceId":"0198c3a0-0000-7000-8000-0000000000c2",\
                "sourceNumber":"FO-00000123","status":"%s",%s%s}""".formatted(TASK, WAREHOUSE_A,
                NotificationEvents.SELLER, status, assignee, more));
    }
}
