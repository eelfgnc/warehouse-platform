package com.wfp.seller.seller.dto;

import com.wfp.seller.application.Address;
import com.wfp.seller.application.Text;
import com.wfp.seller.common.validation.NoNul;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** UC-SELLER-009: an Admin replaces the editable fields; an omitted optional field is cleared. */
public record UpdateSellerRequest(
        @NotBlank @Size(max = 200) @NoNul String companyName,
        @NotBlank @Size(max = 200) @NoNul String contactName,
        @NotNull @Pattern(regexp = "^\\+[1-9][0-9]{1,14}$", message = "must be an E.164 phone number, e.g. +905551234567")
        String phone,
        @NotNull @Valid Address address,
        @Size(max = 50) @NoNul String taxNumber,
        @NotNull @PositiveOrZero Long version) {

    public UpdateSellerRequest {
        companyName = Text.strip(companyName);
        contactName = Text.strip(contactName);
        taxNumber = Text.stripToNull(taxNumber);
    }
}
