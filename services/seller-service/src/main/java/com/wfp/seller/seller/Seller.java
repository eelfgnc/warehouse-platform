package com.wfp.seller.seller;

import com.wfp.seller.application.Address;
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

/** An approved seller company (architecture/database/seller-service.md, 3.2). The ID is the {@code sellerId}. */
@Entity
@Table(name = "seller")
public class Seller {

    @Id
    private UUID id;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

    @Column(name = "keycloak_user_id", nullable = false, updatable = false)
    private UUID keycloakUserId;

    @Column(name = "company_name", nullable = false)
    private String companyName;

    @Column(name = "contact_name", nullable = false)
    private String contactName;

    @Column(nullable = false)
    private String phone;

    @Embedded
    private Address address;

    @Column(name = "tax_number")
    private String taxNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "provisioning_status", nullable = false)
    private ProvisioningStatus provisioningStatus;

    @Column(name = "provisioning_synced_at")
    private Instant provisioningSyncedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Version
    private Long version;

    protected Seller() {
    }

    /** A newly approved seller, not yet provisioned in Keycloak (UC-SELLER-004). */
    public Seller(UUID id, UUID applicationId, UUID keycloakUserId, String companyName, String contactName,
                  String phone, Address address, String taxNumber, UUID approvedBy, Instant now) {
        this.id = id;
        this.applicationId = applicationId;
        this.keycloakUserId = keycloakUserId;
        this.companyName = companyName;
        this.contactName = contactName;
        this.phone = phone;
        this.address = address;
        this.taxNumber = taxNumber;
        this.provisioningStatus = ProvisioningStatus.PENDING;
        this.createdAt = now;
        this.createdBy = approvedBy;
        this.updatedAt = now;
        this.updatedBy = approvedBy;
    }

    public UUID getId() { return id; }
    public UUID getKeycloakUserId() { return keycloakUserId; }
    public ProvisioningStatus getProvisioningStatus() { return provisioningStatus; }
}
