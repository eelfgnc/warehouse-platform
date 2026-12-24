package com.wfp.fulfillment.order.dto;

import com.wfp.fulfillment.common.validation.NoNul;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Buyer personal data (BR-3, BR-12). {@code toString} is overridden so that it cannot end up in a log. */
@Schema(name = "OrderRecipient")
public record Recipient(
        @NotBlank @Size(max = 200) @NoNul String name,
        @Schema(description = "E.164", example = "+15551234567")
        @NotBlank @Pattern(regexp = "^\\+[1-9][0-9]{1,14}$") String phone,
        @NotBlank @Email @Size(max = 254) @NoNul String email,
        @NotNull @Valid Address address) {

    public Recipient {
        name = Texts.stripToNull(name);
        phone = Texts.stripToNull(phone);
        email = Texts.stripToNull(email);
    }

    @Override
    public String toString() {
        return "Recipient[hidden]";
    }

    @Schema(name = "OrderAddress")
    public record Address(
            @NotBlank @Size(max = 200) @NoNul String line1,
            @Size(max = 200) @NoNul String line2,
            @NotBlank @Size(max = 100) @NoNul String city,
            @Size(max = 20) @NoNul String postalCode,
            @Size(max = 100) @NoNul String region,
            @Schema(description = "ISO 3166-1 alpha-2", example = "US")
            @NotNull @Pattern(regexp = "^[A-Z]{2}$") String country) {

        public Address {
            line1 = Texts.stripToNull(line1);
            line2 = Texts.stripToNull(line2);
            city = Texts.stripToNull(city);
            postalCode = Texts.stripToNull(postalCode);
            region = Texts.stripToNull(region);
        }

        @Override
        public String toString() {
            return "Address[hidden]";
        }
    }
}
