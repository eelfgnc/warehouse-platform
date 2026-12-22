package com.wfp.seller.application.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.seller.application.Address;
import com.wfp.seller.application.ApplicationStatus;
import com.wfp.seller.application.SellerApplication;
import com.wfp.seller.seller.ProvisioningStatus;
import com.wfp.seller.seller.Seller;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** The Admin's view of an application (UC-SELLER-003 to 005). Never returned to the applicant. */
public record ApplicationResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) ApplicationStatus status,
        @Schema(requiredMode = REQUIRED) UUID applicantUserId, String applicantEmail,
        @Schema(requiredMode = REQUIRED) String companyName, @Schema(requiredMode = REQUIRED) String contactName,
        @Schema(requiredMode = REQUIRED) String phone, @Schema(requiredMode = REQUIRED) Address address,
        String taxNumber, @Schema(requiredMode = REQUIRED) Instant submittedAt, Instant decidedAt,
        UUID decidedByUserId, @Schema(description = "Only if REJECTED") String rejectionReason,
        @Schema(description = "Only if APPROVED") UUID sellerId,
        @Schema(description = "Only if APPROVED: state of the Keycloak sync") ProvisioningStatus provisioningStatus,
        @Schema(requiredMode = REQUIRED) long version) {

    /** @param seller the seller created from this application, or null */
    public static ApplicationResponse from(SellerApplication a, Seller seller) {
        return new ApplicationResponse(a.getId(), a.getStatus(), a.getApplicantUserId(), a.getApplicantEmail(),
                a.getCompanyName(), a.getContactName(), a.getPhone(), a.getAddress(), a.getTaxNumber(),
                a.getSubmittedAt(), a.getDecidedAt(), a.getDecidedByUserId(), a.getRejectionReason(),
                seller == null ? null : seller.getId(), seller == null ? null : seller.getProvisioningStatus(),
                a.getVersion());
    }
}
