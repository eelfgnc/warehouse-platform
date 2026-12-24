package com.wfp.warehouse.staff;

import com.wfp.warehouse.common.audit.AuditEventPublisher;
import com.wfp.warehouse.staff.StaffIdentityProvider.IdentityProviderException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Pushes the current state of linked staff members to Keycloak (UC-WAREHOUSE-017). A job is leased, its state is read
 * in one snapshot, Keycloak is called without a database transaction, and the result is recorded against the revision
 * that was read, so a change committed during the push is pushed next. Every instance polls.
 */
@Component
@Slf4j
class StaffSyncWorker {

    private final StaffRepository staff;
    private final StaffIdentityProvider identityProvider;
    private final StaffSyncProperties properties;
    private final AuditEventPublisher audit;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final TransactionTemplate snapshot;

    StaffSyncWorker(StaffRepository staff, StaffIdentityProvider identityProvider, StaffSyncProperties properties,
                    AuditEventPublisher audit, Clock clock, PlatformTransactionManager transactionManager) {
        this.staff = staff;
        this.identityProvider = identityProvider;
        this.properties = properties;
        this.audit = audit;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
        this.snapshot = new TransactionTemplate(transactionManager);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.snapshot.setReadOnly(true);
    }

    @Scheduled(scheduler = StaffSyncSchedulerConfig.NAME,
            fixedDelayString = "${warehouse.provisioning.sync.poll-delay}",
            initialDelayString = "${warehouse.provisioning.sync.poll-delay}")
    void poll() {
        processDue();
    }

    /** Works on the due jobs, one claim at a time, and returns how many were attempted. */
    int processDue() {
        int attempted = 0;
        while (attempted < properties.batchSize() && processNext()) {
            attempted++;
        }
        return attempted;
    }

    private record Desired(StaffRecord member, long revision) {
    }

    private boolean processNext() {
        Instant claimedAt = now();
        Instant lease = claimedAt.plus(properties.lease());
        UUID id = transaction.execute(status -> staff.claimDueJob(claimedAt, lease)).orElse(null);
        if (id == null) {
            return false;
        }
        Desired desired = snapshot.execute(status ->
                new Desired(staff.findById(id).orElseThrow(), staff.desiredRevision(id)));
        IdentityProviderException failure = push(desired.member());
        transaction.executeWithoutResult(status -> record(id, lease, desired.revision(), failure));
        return true;
    }

    /** Returns the failure, or null. Any failure counts as an attempt. */
    private IdentityProviderException push(StaffRecord member) {
        var account = new StaffIdentityProvider.Account(member.id(), member.username(), member.firstName(),
                member.lastName(), member.email(), member.role(), member.warehouseIds());
        try {
            identityProvider.sync(member.keycloakUserId(), account, member.status() == StaffStatus.ACTIVE);
            return null;
        } catch (IdentityProviderException e) {
            return e;
        } catch (RuntimeException e) {
            // the message of an unexpected exception is not trusted to be free of the request
            return new IdentityProviderException(IdentityProviderException.UNAVAILABLE, e.getClass().getSimpleName());
        }
    }

    private void record(UUID id, Instant lease, long revision, IdentityProviderException failure) {
        var job = staff.lockJob(id).orElse(null);
        if (job == null) {
            return;
        }
        Instant now = now();
        if (!lease.equals(job.leaseUntil())) {
            // the lease ran out and somebody else took the job: this push may have overwritten a newer one
            log.warn("The lease for the sync of staff member {} was lost; the state is pushed again", id);
            staff.queueSync(id, true, now);
            return;
        }
        if (failure == null) {
            staff.recordSynced(id, revision, now);
            return;
        }
        int attempt = job.attempts() + 1;
        log.warn("Keycloak sync of staff member {} failed (attempt {} of {}): {} {}", id, attempt,
                properties.maxAttempts(), failure.code(), failure.getMessage());
        if (job.desiredRevision() != revision) {
            // a newer state was never tried: it is due at once and cannot be given up with the old one
            staff.recordSyncFailure(id, KeycloakSyncStatus.PENDING,
                    Math.min(attempt, properties.maxAttempts() - 1), now, failure.code(), failure.getMessage(), now);
        } else if (attempt < properties.maxAttempts()) {
            staff.recordSyncFailure(id, KeycloakSyncStatus.PENDING, attempt,
                    now.plus(properties.backoffAfter(attempt)), failure.code(), failure.getMessage(), now);
        } else {
            staff.recordSyncFailure(id, KeycloakSyncStatus.FAILED, attempt, null, failure.code(),
                    failure.getMessage(), now);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("lastErrorCode", failure.code());
            details.put("attempts", attempt);
            audit.recordAsSystem("STAFF_KEYCLOAK_SYNC_FAILED", "STAFF_MEMBER", id, null, details);
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
