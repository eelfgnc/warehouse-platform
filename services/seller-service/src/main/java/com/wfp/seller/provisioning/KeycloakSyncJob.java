package com.wfp.seller.provisioning;

import com.wfp.seller.common.util.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * One desired-state sync of a seller to Keycloak (ADR-0017 B2b, architecture/database/seller-service.md, 3.3).
 * The job does not store the desired state; the worker derives it from the seller.
 */
@Entity
@Table(name = "keycloak_sync_job")
public class KeycloakSyncJob {

    public enum Trigger { APPROVAL, ADMIN_RETRY }

    public enum Status { PENDING, SUCCEEDED, FAILED }

    @Id
    private UUID id;

    @Column(name = "seller_id", nullable = false, updatable = false)
    private UUID sellerId;

    @Column(name = "keycloak_user_id", nullable = false, updatable = false)
    private UUID keycloakUserId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Trigger trigger;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "last_attempt_at")
    private Instant lastAttemptAt;

    @Column(name = "last_error")
    private String lastError;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected KeycloakSyncJob() {
    }

    /** The job of a new approval, due immediately (UC-SELLER-004). */
    public static KeycloakSyncJob forApproval(UUID sellerId, UUID keycloakUserId, UUID approvedBy, Instant now) {
        var job = new KeycloakSyncJob();
        job.id = Ids.newId();
        job.sellerId = sellerId;
        job.keycloakUserId = keycloakUserId;
        job.trigger = Trigger.APPROVAL;
        job.status = Status.PENDING;
        job.nextAttemptAt = now;
        job.createdAt = now;
        job.createdBy = approvedBy;
        job.updatedAt = now;
        return job;
    }
}
