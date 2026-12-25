package com.wfp.warehouse.task.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;

/** The short summary of the source: its state and the size of its lines. */
public record TaskSourceSummary(
        String status,
        @Schema(requiredMode = REQUIRED) int lineCount,
        @Schema(requiredMode = REQUIRED) long totalQuantity) {
}
