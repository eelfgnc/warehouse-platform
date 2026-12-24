package com.wfp.warehouse.task.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.warehouse.task.AssignmentReason;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** One change of the assignee. {@code changedByUserId} is absent for automatic changes. */
public record TaskAssignmentResponse(
        TaskAssigneeResponse from,
        TaskAssigneeResponse to,
        @Schema(requiredMode = REQUIRED) AssignmentReason reason,
        UUID changedByUserId,
        @Schema(requiredMode = REQUIRED) Instant changedAt) {
}
