package com.wfp.seller.application.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.seller.application.Address;
import com.wfp.seller.application.ApplicationStatus;
import com.wfp.seller.application.SellerApplication;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** The applicant's view of their application: never the deciding admin's ID (TL-28 decision of issue #55). */
public record OwnApplicationResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) ApplicationStatus status,
        @Schema(requiredMode = REQUIRED) String companyName, @Schema(requiredMode = REQUIRED) String contactName,
        @Schema(requiredMode = REQUIRED) String phone, @Schema(requiredMode = REQUIRED) Address address,
        String taxNumber, String applicantEmail, @Schema(requiredMode = REQUIRED) Instant submittedAt,
        Instant decidedAt, @Schema(description = "Only if REJECTED") String rejectionReason,
        @Schema(description = "Only if APPROVED") UUID sellerId,
        @Schema(requiredMode = REQUIRED) long version) {

    public static OwnApplicationResponse from(SellerApplication a, UUID sellerId) {
        return new OwnApplicationResponse(a.getId(), a.getStatus(), a.getCompanyName(), a.getContactName(),
                a.getPhone(), a.getAddress(), a.getTaxNumber(), a.getApplicantEmail(), a.getSubmittedAt(),
                a.getDecidedAt(), a.getRejectionReason(), sellerId, a.getVersion());
    }
}
