package com.wfp.warehouse.task.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.warehouse.task.SourceType;
import com.wfp.warehouse.task.TaskStatus;
import com.wfp.warehouse.task.TaskType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** A task card. {@code source} is absent without a source context. */
public record TaskSummaryResponse(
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
        TaskSourceSummary source) {
}
