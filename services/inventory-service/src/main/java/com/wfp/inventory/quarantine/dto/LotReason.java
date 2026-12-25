package com.wfp.inventory.quarantine.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inventory.quarantine.RejectionReason;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "QuarantineLotReason")
public record LotReason(
        @Schema(requiredMode = REQUIRED) RejectionReason reasonCode, @Schema(requiredMode = REQUIRED) int quantity,
        String note) {
}
