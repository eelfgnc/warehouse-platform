package com.wfp.seller.application;

import com.wfp.seller.application.dto.ApplicationResponse;
import com.wfp.seller.application.dto.ApplicationSummaryResponse;
import com.wfp.seller.application.dto.ApproveApplicationRequest;
import com.wfp.seller.application.dto.RejectApplicationRequest;
import com.wfp.seller.common.audit.AuditEventPublisher;
import com.wfp.seller.common.error.ApiException;
import com.wfp.seller.common.outbox.OutboundEvent;
import com.wfp.seller.common.outbox.OutboxPublisher;
import com.wfp.seller.common.security.CurrentUser;
import com.wfp.seller.common.util.Ids;
import com.wfp.seller.common.util.Timestamps;
import com.wfp.seller.provisioning.KeycloakSyncJob;
import com.wfp.seller.provisioning.KeycloakSyncJobRepository;
import com.wfp.seller.seller.Seller;
import com.wfp.seller.seller.SellerRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The Admin's side of seller applications: list, view, approve, reject (UC-SELLER-003 to 005). */
@Service
public class ApplicationReviewService {

    /** A violation of one of these means that the applicant already is a seller (UC-SELLER-004 E5). */
    private static final Set<String> ALREADY_A_SELLER_INDEXES =
            Set.of("ux_seller_application_one_approved", "ux_seller_keycloak_user");

    /** Instants beyond these years do not fit the database type or the ISO-8601 four-digit year. */
    private static final Instant MIN_INSTANT = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant MAX_INSTANT = Instant.parse("9999-12-31T23:59:59.999Z");

    private final SellerApplicationRepository applications;
    private final ApplicationQueryRepository queries;
    private final SellerRepository sellers;
    private final KeycloakSyncJobRepository syncJobs;
    private final OutboxPublisher outbox;
    private final AuditEventPublisher audit;
    private final Clock clock;

    ApplicationReviewService(SellerApplicationRepository applications, ApplicationQueryRepository queries,
                             SellerRepository sellers, KeycloakSyncJobRepository syncJobs, OutboxPublisher outbox,
                             AuditEventPublisher audit, Clock clock) {
        this.applications = applications;
        this.queries = queries;
        this.sellers = sellers;
        this.syncJobs = syncJobs;
        this.outbox = outbox;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Page<ApplicationSummaryResponse> list(ApplicationFilter filter, ApplicationSort sort, int page, int size) {
        requireInRange("submittedFrom", filter.submittedFrom());
        requireInRange("submittedTo", filter.submittedTo());
        return queries.search(filter, sort, page, size).map(ApplicationSummaryResponse::from);
    }

    @Transactional(readOnly = true)
    public ApplicationResponse get(UUID applicationId) {
        SellerApplication application = applications.findById(applicationId)
                .orElseThrow(() -> notFound(applicationId));
        // only for APPROVED: an approval that commits between the two reads must not add a seller to a PENDING answer
        Seller seller = application.getStatus() == ApplicationStatus.APPROVED
                ? sellers.findByApplicationId(applicationId).orElse(null) : null;
        return ApplicationResponse.from(application, seller);
    }

    /**
     * UC-SELLER-004. Record first (ADR-0017 B2b): the decision, the seller, the sync job, the event and the audit
     * entry are one transaction. Keycloak is not called here.
     */
    @Transactional
    public ApplicationResponse approve(CurrentUser admin, UUID applicationId, ApproveApplicationRequest request) {
        SellerApplication application = lockPending(applicationId, request.version());
        Instant now = now();
        UUID applicant = application.getApplicantUserId();
        Seller seller = new Seller(Ids.newId(), application.getId(), applicant, application.getCompanyName(),
                application.getContactName(), application.getPhone(), application.getAddress(),
                application.getTaxNumber(), admin.userId(), now);
        application.approve(admin.userId(), now);
        try {
            applications.flush();
            sellers.saveAndFlush(seller);
        } catch (DataIntegrityViolationException e) {
            if (e.getCause() instanceof ConstraintViolationException cve
                    && cve.getConstraintName() != null
                    && ALREADY_A_SELLER_INDEXES.contains(cve.getConstraintName())) {
                throw SellerApplicationService.alreadyASeller();
            }
            throw e;
        }
        syncJobs.save(KeycloakSyncJob.forApproval(seller.getId(), applicant, admin.userId(), now));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("applicationId", application.getId().toString());
        data.put("applicantUserId", applicant.toString());
        data.put("sellerId", seller.getId().toString());
        data.put("companyName", application.getCompanyName());
        data.put("approvedByUserId", admin.userId().toString());
        data.put("approvedAt", Timestamps.format(now));
        publish("seller.SellerApplicationApproved.v1", application, seller.getId(), data);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("sellerId", seller.getId().toString());
        details.put("companyName", application.getCompanyName());
        audit.record("SELLER_APPLICATION_APPROVED", "SELLER_APPLICATION", application.getId(), seller.getId(),
                details);
        return ApplicationResponse.from(application, seller);
    }

    /** UC-SELLER-005. The Keycloak account stays as it is; the applicant may apply again. */
    @Transactional
    public ApplicationResponse reject(CurrentUser admin, UUID applicationId, RejectApplicationRequest request) {
        String reason = request.reason();
        if (reason == null) {
            throw ApiException.unprocessable("REJECTION_REASON_REQUIRED", "A rejection needs a reason.");
        }
        SellerApplication application = lockPending(applicationId, request.version());
        Instant now = now();
        application.reject(reason, admin.userId(), now);
        applications.flush(); // the response carries the new version

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("applicationId", application.getId().toString());
        data.put("applicantUserId", application.getApplicantUserId().toString());
        data.put("reason", reason);
        data.put("rejectedByUserId", admin.userId().toString());
        data.put("rejectedAt", Timestamps.format(now));
        publish("seller.SellerApplicationRejected.v1", application, null, data);

        audit.record("SELLER_APPLICATION_REJECTED", "SELLER_APPLICATION", application.getId(), null,
                Map.of("reason", reason));
        return ApplicationResponse.from(application, null);
    }

    /**
     * The row stays locked until the end of the transaction. A parallel decision waits here, then sees the committed
     * status and gets {@code APPLICATION_NOT_PENDING} instead of failing on the optimistic lock.
     */
    private SellerApplication lockPending(UUID applicationId, long expectedVersion) {
        SellerApplication application = applications.findForUpdate(applicationId)
                .orElseThrow(() -> notFound(applicationId));
        if (application.getStatus() != ApplicationStatus.PENDING) {
            throw ApiException.conflict("APPLICATION_NOT_PENDING", "The application was already decided.");
        }
        if (application.getVersion() != expectedVersion) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The application was changed in the meantime. Reload it and try again.");
        }
        return application;
    }

    private void publish(String type, SellerApplication application, UUID sellerId, Map<String, Object> data) {
        String id = application.getId().toString();
        outbox.publish(new OutboundEvent(SellerApplicationService.TOPIC, id, type, id, sellerId, data));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static void requireInRange(String name, Instant value) {
        if (value != null && (value.isBefore(MIN_INSTANT) || value.isAfter(MAX_INSTANT))) {
            throw ApiException.invalidParameter(name, "OUT_OF_RANGE", "must be in the years 1 to 9999");
        }
    }

    private static ApiException notFound(UUID applicationId) {
        return ApiException.notFound("Application " + applicationId + " was not found.");
    }
}
