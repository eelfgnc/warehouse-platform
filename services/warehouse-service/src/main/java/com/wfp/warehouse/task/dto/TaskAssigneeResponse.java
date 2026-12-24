package com.wfp.warehouse.task.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** A staff member as a task shows them. */
public record TaskAssigneeResponse(
        @Schema(requiredMode = REQUIRED) UUID staffMemberId,
        @Schema(requiredMode = REQUIRED) String displayName) {
}
