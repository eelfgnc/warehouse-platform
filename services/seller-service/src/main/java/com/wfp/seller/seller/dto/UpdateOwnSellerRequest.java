package com.wfp.seller.seller.dto;

import com.wfp.seller.application.Address;
import com.wfp.seller.application.Text;
import com.wfp.seller.common.validation.NoNul;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * UC-SELLER-008: a seller replaces their editable fields; an omitted optional field is cleared.
 *
 * @param companyName only here to be refused (TL-27): a seller must notice that this field is not changed
 */
public record UpdateOwnSellerRequest(
        @Schema(hidden = true) @Null(message = "can only be changed by an admin") Object companyName,
        @NotBlank @Size(max = 200) @NoNul String contactName,
        @NotNull @Pattern(regexp = "^\\+[1-9][0-9]{1,14}$", message = "must be an E.164 phone number, e.g. +905551234567")
        String phone,
        @NotNull @Valid Address address,
        @Size(max = 50) @NoNul String taxNumber,
        @NotNull @PositiveOrZero Long version) {

    public UpdateOwnSellerRequest {
        contactName = Text.strip(contactName);
        taxNumber = Text.stripToNull(taxNumber);
    }
}
