package com.wfp.seller.provisioning;

import com.wfp.seller.common.audit.AuditEventPublisher;
import com.wfp.seller.provisioning.SellerAccessGranter.ProvisioningException;
import com.wfp.seller.seller.Seller;
import com.wfp.seller.seller.SellerRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Pushes the access of approved sellers to Keycloak (UC-SELLER-006, architecture/database/seller-service.md, 3.3).
 * Every job runs in its own transaction and keeps its row locked during the Keycloak call, so with
 * {@code SKIP LOCKED} two instances never work on the same job and a crash leaves nothing to clean up.
 */
@Component
class KeycloakSyncWorker {

    private static final Logger log = LoggerFactory.getLogger(KeycloakSyncWorker.class);

    private final KeycloakSyncJobRepository jobs;
    private final SellerRepository sellers;
    private final SellerAccessGranter keycloak;
    private final ProvisioningProperties properties;
    private final AuditEventPublisher audit;
    private final Clock clock;
    private final TransactionTemplate tx;

    KeycloakSyncWorker(KeycloakSyncJobRepository jobs, SellerRepository sellers, SellerAccessGranter keycloak,
                       ProvisioningProperties properties, AuditEventPublisher audit, Clock clock,
                       PlatformTransactionManager transactions) {
        this.jobs = jobs;
        this.sellers = sellers;
        this.keycloak = keycloak;
        this.properties = properties;
        this.audit = audit;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactions);
    }

    @Scheduled(scheduler = ProvisioningSchedulerConfig.NAME, fixedDelayString = "${seller.provisioning.poll-delay}",
            initialDelayString = "${seller.provisioning.poll-delay}")
    void poll() {
        processDue();
    }

    /** Works on the due jobs, oldest first, and returns how many were attempted. */
    int processDue() {
        int attempted = 0;
        while (attempted < properties.batchSize() && Boolean.TRUE.equals(tx.execute(status -> processNext()))) {
            attempted++;
        }
        return attempted;
    }

    private boolean processNext() {
        KeycloakSyncJob job = jobs.lockNextDue(now()).orElse(null);
        if (job == null) {
            return false;
        }
        // only the user linked to the seller, never one named by the job alone (BR-4)
        String error = sellers.existsByIdAndKeycloakUserId(job.getSellerId(), job.getKeycloakUserId())
                ? grant(job) : "The job's user is not the user of the seller";

        Instant now = now();
        if (error == null) {
            job.succeed(now);
            seller(job).provisioned(now);
            log.info("Seller {} provisioned in Keycloak (job {})", job.getSellerId(), job.getId());
            return true;
        }
        int attempt = job.getAttemptCount() + 1;
        boolean last = attempt >= properties.maxAttempts();
        job.fail(error, last ? null : now.plus(properties.backoffAfter(attempt)), now);
        log.warn("Provisioning of seller {} failed (job {}, attempt {} of {}): {}", job.getSellerId(), job.getId(),
                attempt, properties.maxAttempts(), error);
        if (last) {
            seller(job).provisioningFailed(now);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("attempts", attempt);
            details.put("lastError", error);
            audit.recordAsSystem("SELLER_PROVISIONING_FAILED", "SELLER", job.getSellerId(), job.getSellerId(), details);
        }
        return true;
    }

    /** Returns the reason of a failure, or null. Any failure counts as an attempt, or the job would block the queue. */
    private String grant(KeycloakSyncJob job) {
        try {
            keycloak.grant(job.getKeycloakUserId(), job.getSellerId());
            return null;
        } catch (ProvisioningException e) {
            return e.getMessage();
        } catch (RuntimeException e) {
            log.error("Unexpected error while provisioning seller {} (job {})", job.getSellerId(), job.getId(), e);
            return "Unexpected error: " + e.getClass().getSimpleName();
        }
    }

    private Seller seller(KeycloakSyncJob job) {
        return sellers.findForUpdate(job.getSellerId()).orElseThrow();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
