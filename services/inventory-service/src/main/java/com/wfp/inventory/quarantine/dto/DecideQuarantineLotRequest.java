package com.wfp.inventory.quarantine.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inventory.common.validation.CountryCode;
import com.wfp.inventory.common.validation.NoNul;
import com.wfp.inventory.quarantine.LotDecision;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * UC-INVENTORY-006. Only the formats are checked here; a missing part of the recipient is
 * {@code RETURN_RECIPIENT_REQUIRED}, which the service decides. A blank value counts as missing, everything else is kept
 * exactly as sent. The recipient is personal data, so no {@code toString} shows it.
 */
@Schema(name = "DecideQuarantineLotRequest")
public record DecideQuarantineLotRequest(
        @NotNull @Schema(description = "The current version of the lot") Long version,
        @NotNull LotDecision decision,
        @Schema(description = "Required for RETURN_TO_SELLER, not allowed for DISPOSE")
        @Valid Recipient returnRecipient) {

    @Override
    public String toString() {
        return "DecideQuarantineLotRequest[version=" + version + ", decision=" + decision + "]";
    }

    @Schema(name = "QuarantineReturnRecipientRequest")
    public record Recipient(
            @Schema(requiredMode = REQUIRED) @Size(max = 200) @NoNul String name,
            @Schema(requiredMode = REQUIRED, description = "E.164", example = "+15551234567")
            @Pattern(regexp = "^\\+[1-9][0-9]{1,14}$", message = "must be an E.164 phone number") String phone,
            @Schema(requiredMode = REQUIRED) @Email @Size(max = 254) @NoNul String email,
            @Schema(requiredMode = REQUIRED) @Valid Address address) {

        public Recipient {
            name = nullIfBlank(name);
            phone = nullIfBlank(phone);
            email = nullIfBlank(email);
        }

        @Override
        public String toString() {
            return "Recipient[redacted]";
        }
    }

    @Schema(name = "QuarantineReturnAddressRequest")
    public record Address(
            @Schema(requiredMode = REQUIRED) @Size(max = 200) @NoNul String line1,
            @Size(max = 200) @NoNul String line2,
            @Schema(requiredMode = REQUIRED) @Size(max = 100) @NoNul String city,
            @Schema(requiredMode = REQUIRED) @Size(max = 20) @NoNul String postalCode,
            @Size(max = 100) @NoNul String region,
            @Schema(requiredMode = REQUIRED, description = "ISO 3166-1 alpha-2", example = "US")
            @CountryCode String country) {

        public Address {
            line1 = nullIfBlank(line1);
            line2 = nullIfBlank(line2);
            city = nullIfBlank(city);
            postalCode = nullIfBlank(postalCode);
            region = nullIfBlank(region);
            country = nullIfBlank(country);
        }

        @Override
        public String toString() {
            return "Address[redacted]";
        }
    }

    private static String nullIfBlank(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
