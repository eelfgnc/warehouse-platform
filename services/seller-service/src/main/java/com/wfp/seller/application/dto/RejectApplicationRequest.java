package com.wfp.seller.application.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.seller.application.Text;
import com.wfp.seller.common.validation.NoNul;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * UC-SELLER-005. A missing or blank reason has its own error code ({@code REJECTION_REASON_REQUIRED}), so the
 * service checks it and there is no {@code @NotBlank} here.
 */
public record RejectApplicationRequest(
        @Schema(requiredMode = REQUIRED, maxLength = 1000, description = "Shown to the applicant")
        @Size(max = 1000) @NoNul String reason,
        @Schema(requiredMode = REQUIRED, description = "The version the decision is based on")
        @NotNull @PositiveOrZero Long version) {

    public RejectApplicationRequest {
        reason = Text.stripToNull(reason);
    }
}
