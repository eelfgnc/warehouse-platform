package com.wfp.seller.seller.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.seller.application.Address;
import com.wfp.seller.provisioning.KeycloakSyncJob;
import com.wfp.seller.seller.ProvisioningStatus;
import com.wfp.seller.seller.Seller;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** A seller profile (UC-SELLER-007, main flow 6). The details of the sync job are for admins only (TL-19). */
public record SellerResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) UUID applicationId,
        @Schema(requiredMode = REQUIRED) String companyName, @Schema(requiredMode = REQUIRED) String contactName,
        @Schema(requiredMode = REQUIRED) String phone, @Schema(requiredMode = REQUIRED) Address address,
        String taxNumber, @Schema(requiredMode = REQUIRED) ProvisioningStatus provisioningStatus,
        Instant provisioningSyncedAt,
        @Schema(description = "Admin only: failed attempts of the latest Keycloak sync") Integer attemptCount,
        @Schema(description = "Admin only: technical reason of the last failed attempt") String lastError,
        @Schema(description = "Admin only") Instant lastAttemptAt,
        @Schema(requiredMode = REQUIRED) Instant createdAt, @Schema(requiredMode = REQUIRED) Instant updatedAt,
        @Schema(requiredMode = REQUIRED) long version) {

    /** @param job the latest sync job if the caller is an admin, otherwise null */
    public static SellerResponse from(Seller s, KeycloakSyncJob job) {
        return new SellerResponse(s.getId(), s.getApplicationId(), s.getCompanyName(), s.getContactName(), s.getPhone(),
                s.getAddress(), s.getTaxNumber(), s.getProvisioningStatus(), s.getProvisioningSyncedAt(),
                job == null ? null : job.getAttemptCount(), job == null ? null : job.getLastError(),
                job == null ? null : job.getLastAttemptAt(), s.getCreatedAt(), s.getUpdatedAt(), s.getVersion());
    }
}
