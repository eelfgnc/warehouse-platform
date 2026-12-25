package com.wfp.inventory.quarantine.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;

/** Where the seller wants the goods back. Personal data: only for the owner and in-scope staff, never logged. */
@Schema(name = "QuarantineReturnRecipient")
public record ReturnRecipient(
        @Schema(requiredMode = REQUIRED) String name, @Schema(requiredMode = REQUIRED) String phone,
        @Schema(requiredMode = REQUIRED) String email, @Schema(requiredMode = REQUIRED) Address address) {

    @Schema(name = "QuarantineReturnAddress")
    public record Address(
            @Schema(requiredMode = REQUIRED) String line1, String line2, @Schema(requiredMode = REQUIRED) String city,
            @Schema(requiredMode = REQUIRED) String postalCode, String region,
            @Schema(requiredMode = REQUIRED) String country) {
    }

    /** The personal data stays out of logs, also by accident. */
    @Override
    public String toString() {
        return "ReturnRecipient[redacted]";
    }
}
