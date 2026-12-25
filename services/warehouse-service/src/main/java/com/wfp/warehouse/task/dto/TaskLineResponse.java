package com.wfp.warehouse.task.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** One line of the source of a task. */
public record TaskLineResponse(
        @Schema(requiredMode = REQUIRED) UUID productId,
        @Schema(requiredMode = REQUIRED) String sku,
        @Schema(requiredMode = REQUIRED) long quantity,
        String locationCode,
        Integer unitCount) {
}
