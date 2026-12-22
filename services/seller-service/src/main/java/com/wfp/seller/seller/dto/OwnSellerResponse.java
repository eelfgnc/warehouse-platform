package com.wfp.seller.seller.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.seller.application.Address;
import com.wfp.seller.seller.Seller;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** The seller's view of their own profile (UC-SELLER-008), without anything about provisioning. */
public record OwnSellerResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String companyName,
        @Schema(requiredMode = REQUIRED) String contactName, @Schema(requiredMode = REQUIRED) String phone,
        @Schema(requiredMode = REQUIRED) Address address, String taxNumber,
        @Schema(requiredMode = REQUIRED) Instant createdAt, @Schema(requiredMode = REQUIRED) Instant updatedAt,
        @Schema(requiredMode = REQUIRED) long version) {

    public static OwnSellerResponse from(Seller s) {
        return new OwnSellerResponse(s.getId(), s.getCompanyName(), s.getContactName(), s.getPhone(), s.getAddress(),
                s.getTaxNumber(), s.getCreatedAt(), s.getUpdatedAt(), s.getVersion());
    }
}
