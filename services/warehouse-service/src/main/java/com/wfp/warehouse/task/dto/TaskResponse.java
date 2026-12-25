package com.wfp.warehouse.task.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.warehouse.task.SourceType;
import com.wfp.warehouse.task.TaskStatus;
import com.wfp.warehouse.task.TaskType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A task with its source context and assignment history, oldest first. */
public record TaskResponse(
        @Schema(requiredMode = REQUIRED) UUID id,
        @Schema(requiredMode = REQUIRED) TaskType type,
        @Schema(requiredMode = REQUIRED) TaskStatus status,
        @Schema(requiredMode = REQUIRED) UUID warehouseId,
        @Schema(requiredMode = REQUIRED) UUID sellerId,
        @Schema(requiredMode = REQUIRED) SourceType sourceType,
        @Schema(requiredMode = REQUIRED) UUID sourceId,
        @Schema(requiredMode = REQUIRED) String sourceNumber,
        TaskAssigneeResponse assignee,
        Instant assignedAt,
        Instant startedAt,
        @Schema(requiredMode = REQUIRED) Instant createdAt,
        @Schema(requiredMode = REQUIRED) long version,
        Instant completedAt,
        UUID completedByUserId,
        Instant cancelledAt,
        String cancelReason,
        TaskSourceResponse source,
        @Schema(requiredMode = REQUIRED) List<TaskAssignmentResponse> assignmentHistory) {
}
