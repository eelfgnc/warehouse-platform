package com.wfp.warehouse.task.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** The source context of a task. No buyer data. */
public record TaskSourceResponse(
        String status,
        @Schema(requiredMode = REQUIRED) TaskSourceAttributes attributes,
        @Schema(requiredMode = REQUIRED) List<TaskLineResponse> lines) {
}
