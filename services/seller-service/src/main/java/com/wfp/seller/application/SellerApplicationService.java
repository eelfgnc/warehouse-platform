package com.wfp.seller.application;

import com.wfp.seller.application.dto.OwnApplicationResponse;
import com.wfp.seller.application.dto.SubmitApplicationRequest;
import com.wfp.seller.common.audit.AuditEventPublisher;
import com.wfp.seller.common.error.ApiException;
import com.wfp.seller.common.outbox.OutboundEvent;
import com.wfp.seller.common.outbox.OutboxPublisher;
import com.wfp.seller.common.security.CurrentUser;
import com.wfp.seller.common.util.Ids;
import com.wfp.seller.common.util.Timestamps;
import com.wfp.seller.seller.Seller;
import com.wfp.seller.seller.SellerRepository;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SellerApplicationService {

    static final String TOPIC = "seller.seller-application.events";
    private static final String ONE_PENDING_INDEX = "ux_seller_application_one_pending";
    private static final int MAX_EMAIL = 254;

    private final SellerApplicationRepository applications;
    private final SellerRepository sellers;
    private final OutboxPublisher outbox;
    private final AuditEventPublisher audit;
    private final Clock clock;

    SellerApplicationService(SellerApplicationRepository applications, SellerRepository sellers,
                             OutboxPublisher outbox, AuditEventPublisher audit, Clock clock) {
        this.applications = applications;
        this.sellers = sellers;
        this.outbox = outbox;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * UC-SELLER-001. The application, its event and the audit entry are written in one transaction. "At most one
     * pending application" is decided by the partial unique index; the check before only answers the common case.
     *
     * @param email the token's {@code email} claim, or null
     */
    @Transactional
    public OwnApplicationResponse submit(CurrentUser user, String email, SubmitApplicationRequest request) {
        UUID applicant = user.userId();
        // An approved applicant has no SELLER role until the Keycloak sync ran, so the application counts too.
        // "Pending" is read first: if an approval commits between the reads, the second one sees the seller.
        boolean pending = applications.existsByApplicantUserIdAndStatus(applicant, ApplicationStatus.PENDING);
        if (user.isSeller() || isApproved(applicant)) {
            throw alreadyASeller();
        }
        if (pending) {
            throw alreadyPending();
        }

        var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        // longer than any valid address: keep the application, without an unusable e-mail
        String snapshot = email == null || email.isBlank() || email.length() > MAX_EMAIL ? null : email;
        var application = new SellerApplication(Ids.newId(), applicant, snapshot, request.companyName(),
                request.contactName(), request.phone(), request.address(), request.taxNumber(), now);
        try {
            applications.saveAndFlush(application);
        } catch (DataIntegrityViolationException e) {
            if (e.getCause() instanceof ConstraintViolationException cve
                    && ONE_PENDING_INDEX.equals(cve.getConstraintName())) {
                throw alreadyPending();
            }
            throw e;
        }

        // The insert waits for a parallel application of the same user. If that one was approved in the meantime, the
        // index allows this one, so look again. From here on no other application of the user can be approved.
        if (isApproved(applicant)) {
            throw alreadyASeller();
        }

        String id = application.getId().toString();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("applicationId", id);
        data.put("applicantUserId", applicant.toString());
        data.put("companyName", application.getCompanyName());
        data.put("country", application.getAddress().country());
        data.put("submittedAt", Timestamps.format(now));
        outbox.publish(new OutboundEvent(TOPIC, id, "seller.SellerApplicationSubmitted.v1", id, null, data));

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("companyName", application.getCompanyName());
        details.put("country", application.getAddress().country());
        audit.record("SELLER_APPLICATION_SUBMITTED", "SELLER_APPLICATION", application.getId(), null, details);
        return OwnApplicationResponse.from(application, null);
    }

    /** UC-SELLER-002: the caller's latest application, looked up only by the token's {@code sub}. */
    @Transactional(readOnly = true)
    public OwnApplicationResponse latest(CurrentUser user) {
        return applications.findFirstByApplicantUserIdOrderBySubmittedAtDescIdDesc(user.userId())
                .map(a -> OwnApplicationResponse.from(a, a.getStatus() == ApplicationStatus.APPROVED
                        ? sellers.findByApplicationId(a.getId()).map(Seller::getId).orElse(null)
                        : null))
                .orElseThrow(() -> ApiException.notFound("You have not submitted an application yet."));
    }

    private boolean isApproved(UUID applicant) {
        return applications.existsByApplicantUserIdAndStatus(applicant, ApplicationStatus.APPROVED)
                || sellers.existsByKeycloakUserId(applicant);
    }

    static ApiException alreadyASeller() {
        return ApiException.conflict("ALREADY_A_SELLER", "This account already belongs to a seller.");
    }

    private static ApiException alreadyPending() {
        return ApiException.conflict("APPLICATION_ALREADY_PENDING", "Your application is already being reviewed.");
    }
}
