package com.wfp.seller.application.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/** UC-SELLER-004. */
public record ApproveApplicationRequest(
        @Schema(requiredMode = REQUIRED, description = "The version the decision is based on")
        @NotNull @PositiveOrZero Long version) {
}
