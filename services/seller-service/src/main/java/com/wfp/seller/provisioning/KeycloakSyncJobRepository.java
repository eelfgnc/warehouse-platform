package com.wfp.seller.provisioning;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface KeycloakSyncJobRepository extends JpaRepository<KeycloakSyncJob, UUID> {

    Optional<KeycloakSyncJob> findBySellerIdAndStatus(UUID sellerId, KeycloakSyncJob.Status status);

    Optional<KeycloakSyncJob> findFirstBySellerIdOrderByCreatedAtDescIdDesc(UUID sellerId);

    @Query(value = """
            SELECT * FROM keycloak_sync_job WHERE status = 'PENDING' AND next_attempt_at <= :now
            ORDER BY next_attempt_at LIMIT 1 FOR UPDATE SKIP LOCKED""", nativeQuery = true)
    Optional<KeycloakSyncJob> lockNextDue(Instant now);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from KeycloakSyncJob j where j.sellerId = :sellerId and j.status = PENDING")
    Optional<KeycloakSyncJob> lockPending(UUID sellerId);
}
