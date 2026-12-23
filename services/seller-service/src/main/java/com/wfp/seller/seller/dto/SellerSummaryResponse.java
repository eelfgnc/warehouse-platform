package com.wfp.seller.seller.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.seller.seller.ProvisioningStatus;
import com.wfp.seller.seller.Seller;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** One item of the seller lists (UC-SELLER-007, main flow 5). */
public record SellerSummaryResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String companyName,
        @Schema(requiredMode = REQUIRED) String contactName, @Schema(requiredMode = REQUIRED) String country,
        @Schema(requiredMode = REQUIRED) ProvisioningStatus provisioningStatus,
        @Schema(requiredMode = REQUIRED) Instant createdAt) {

    public static SellerSummaryResponse from(Seller s) {
        return new SellerSummaryResponse(s.getId(), s.getCompanyName(), s.getContactName(), s.getAddress().country(),
                s.getProvisioningStatus(), s.getCreatedAt());
    }
}
