package com.wfp.seller.provisioning;

import com.wfp.seller.common.audit.AuditEventPublisher;
import com.wfp.seller.common.error.ApiException;
import com.wfp.seller.common.security.CurrentUser;
import com.wfp.seller.seller.Seller;
import com.wfp.seller.seller.SellerRepository;
import com.wfp.seller.seller.dto.SellerResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The Admin's part of UC-SELLER-006. */
@Service
public class ProvisioningService {

    private final KeycloakSyncJobRepository jobs;
    private final SellerRepository sellers;
    private final AuditEventPublisher audit;
    private final Clock clock;

    ProvisioningService(KeycloakSyncJobRepository jobs, SellerRepository sellers, AuditEventPublisher audit, Clock clock) {
        this.jobs = jobs;
        this.sellers = sellers;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * Makes the open job due now, or creates a new one (repair of a {@code SYNCED} seller included, TL-16). Keycloak is
     * not called here. Lock order is job, then seller, as in the worker.
     */
    @Transactional
    public SellerResponse retry(CurrentUser admin, UUID sellerId) {
        // waits while the worker is busy with the job; if the job is finished then, it is not found any more
        KeycloakSyncJob open = jobs.lockPending(sellerId).orElse(null);
        Seller seller = sellers.findForUpdate(sellerId)
                .orElseThrow(() -> ApiException.notFound("Seller " + sellerId + " was not found."));
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        String previousStatus = seller.getProvisioningStatus().name();
        boolean created = false;
        if (open != null) {
            open.makeDue(now);
        } else {
            // another retry may have created a job while this one waited for the seller; that job is due already
            open = jobs.findBySellerIdAndStatus(sellerId, KeycloakSyncJob.Status.PENDING).orElse(null);
            if (open == null) {
                open = jobs.save(KeycloakSyncJob.forAdminRetry(sellerId, seller.getKeycloakUserId(), admin.userId(), now));
                seller.provisioningRequested(admin.userId(), now);
                created = true;
            }
        }
        jobs.flush();

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("previousProvisioningStatus", previousStatus);
        details.put("newJob", created);
        audit.record("SELLER_PROVISIONING_RETRIED", "SELLER", sellerId, sellerId, details);
        return SellerResponse.from(seller, open);
    }
}
