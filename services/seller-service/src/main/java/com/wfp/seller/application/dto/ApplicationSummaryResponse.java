package com.wfp.seller.application.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.seller.application.ApplicationStatus;
import com.wfp.seller.application.SellerApplication;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** One item of the Admin's application list (UC-SELLER-003). */
public record ApplicationSummaryResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String companyName,
        @Schema(requiredMode = REQUIRED) String contactName, @Schema(requiredMode = REQUIRED) String country,
        String applicantEmail, @Schema(requiredMode = REQUIRED) ApplicationStatus status,
        @Schema(requiredMode = REQUIRED) Instant submittedAt, Instant decidedAt) {

    public static ApplicationSummaryResponse from(SellerApplication a) {
        return new ApplicationSummaryResponse(a.getId(), a.getCompanyName(), a.getContactName(),
                a.getAddress().country(), a.getApplicantEmail(), a.getStatus(), a.getSubmittedAt(), a.getDecidedAt());
    }
}
