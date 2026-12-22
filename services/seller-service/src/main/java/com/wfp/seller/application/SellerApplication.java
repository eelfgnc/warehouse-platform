package com.wfp.seller.application;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/** One application of one Keycloak user (architecture/database/seller-service.md, 3.1). The submitted data never changes. */
@Entity
@Table(name = "seller_application")
public class SellerApplication {

    @Id
    private UUID id;

    @Column(name = "applicant_user_id", nullable = false, updatable = false)
    private UUID applicantUserId;

    @Column(name = "applicant_email", updatable = false)
    private String applicantEmail;

    @Column(name = "company_name", nullable = false, updatable = false)
    private String companyName;

    @Column(name = "contact_name", nullable = false, updatable = false)
    private String contactName;

    @Column(nullable = false, updatable = false)
    private String phone;

    @Embedded
    private Address address;

    @Column(name = "tax_number", updatable = false)
    private String taxNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ApplicationStatus status;

    @Column(name = "rejection_reason")
    private String rejectionReason;

    @Column(name = "decided_by_user_id")
    private UUID decidedByUserId;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "submitted_at", nullable = false, updatable = false)
    private Instant submittedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected SellerApplication() {
    }

    /** A new, pending application (UC-SELLER-001). */
    SellerApplication(UUID id, UUID applicantUserId, String applicantEmail, String companyName, String contactName,
                      String phone, Address address, String taxNumber, Instant now) {
        this.id = id;
        this.applicantUserId = applicantUserId;
        this.applicantEmail = applicantEmail;
        this.companyName = companyName;
        this.contactName = contactName;
        this.phone = phone;
        this.address = address;
        this.taxNumber = taxNumber;
        this.status = ApplicationStatus.PENDING;
        this.submittedAt = now;
        this.updatedAt = now;
    }

    /** UC-SELLER-004; the caller checks that the application is pending. */
    void approve(UUID admin, Instant now) {
        decide(ApplicationStatus.APPROVED, admin, now);
    }

    /** UC-SELLER-005; the caller checks that the application is pending. */
    void reject(String reason, UUID admin, Instant now) {
        this.rejectionReason = reason;
        decide(ApplicationStatus.REJECTED, admin, now);
    }

    private void decide(ApplicationStatus decision, UUID admin, Instant now) {
        this.status = decision;
        this.decidedByUserId = admin;
        this.decidedAt = now;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getApplicantUserId() { return applicantUserId; }
    public String getApplicantEmail() { return applicantEmail; }
    public String getCompanyName() { return companyName; }
    public String getContactName() { return contactName; }
    public String getPhone() { return phone; }
    public Address getAddress() { return address; }
    public String getTaxNumber() { return taxNumber; }
    public ApplicationStatus getStatus() { return status; }
    public String getRejectionReason() { return rejectionReason; }
    public UUID getDecidedByUserId() { return decidedByUserId; }
    public Instant getDecidedAt() { return decidedAt; }
    public Instant getSubmittedAt() { return submittedAt; }
    public long getVersion() { return version == null ? 0L : version; }
}
