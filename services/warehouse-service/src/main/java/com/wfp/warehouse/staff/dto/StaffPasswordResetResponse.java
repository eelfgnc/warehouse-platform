package com.wfp.warehouse.staff.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * The answer to a password reset. Only the first answer carries {@code temporaryPassword}; what is stored for an
 * idempotent replay has none (UC-WAREHOUSE-015 BR-6).
 */
public record StaffPasswordResetResponse(
        @Schema(requiredMode = REQUIRED) UUID staffMemberId,
        @Schema(description = "One-time password, shown only in the first answer; not part of a replay.")
        String temporaryPassword) {

    /** Spring MVC writes response objects to its debug log. */
    @Override
    public String toString() {
        return "StaffPasswordResetResponse[staffMemberId=" + staffMemberId + "]";
    }
}
