package com.wfp.warehouse.task.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record AssignTaskRequest(
        @Schema(requiredMode = REQUIRED) @NotNull UUID assigneeStaffMemberId,
        @Schema(requiredMode = REQUIRED) @NotNull Long version) {
}
