package com.wfp.seller.application.dto;

import com.wfp.seller.application.Address;
import com.wfp.seller.application.Text;
import com.wfp.seller.common.validation.NoNul;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** UC-SELLER-001. The applicant and the e-mail come from the token only and are not part of the request. */
public record SubmitApplicationRequest(
        @NotBlank @Size(max = 200) @NoNul String companyName,
        @NotBlank @Size(max = 200) @NoNul String contactName,
        @NotNull @Pattern(regexp = "^\\+[1-9][0-9]{1,14}$", message = "must be an E.164 phone number, e.g. +905551234567")
        String phone,
        @NotNull @Valid Address address,
        @Size(max = 50) @NoNul String taxNumber) {

    public SubmitApplicationRequest {
        companyName = Text.strip(companyName);
        contactName = Text.strip(contactName);
        taxNumber = Text.stripToNull(taxNumber);
    }
}
