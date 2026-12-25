package com.wfp.activity.notification;

import com.wfp.activity.common.inbox.IdempotentConsumer;
import com.wfp.activity.common.inbox.IncomingEvent;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code seller.seller-application.events} (UC-ACTIVITY-004): Admins learn of a new application, the applicant of
 * the decision. The applicant has no seller or role yet, so the audience is the user.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class SellerApplicationNotificationListener {

    static final String TOPIC = "seller.seller-application.events";
    static final String SUBMITTED = "seller.SellerApplicationSubmitted.v1";
    static final String APPROVED = "seller.SellerApplicationApproved.v1";
    static final String REJECTED = "seller.SellerApplicationRejected.v1";

    private final EventNotifications notifications;
    private final IdempotentConsumer inbox;

    @KafkaListener(topics = TOPIC)
    void onMessage(String json) {
        notifications.consume(TOPIC, json, this::draft);
    }

    Optional<NotificationDraft> draft(IncomingEvent event) {
        return switch (event.type()) {
            case SUBMITTED -> Optional.of(submitted(inbox.data(event, Submitted.class)));
            case APPROVED -> Optional.of(approved(inbox.data(event, Approved.class)));
            case REJECTED -> Optional.of(rejected(inbox.data(event, Rejected.class)));
            default -> Optional.empty();
        };
    }

    private static NotificationDraft submitted(Submitted data) {
        return new NotificationDraft(NotificationType.SELLER_APPLICATION_SUBMITTED, Audience.admins(),
                data.applicationId(), Payload.instant(data.submittedAt(), "submittedAt"),
                Map.of("companyName", data.companyName(), "country", data.country()));
    }

    private static NotificationDraft approved(Approved data) {
        return new NotificationDraft(NotificationType.SELLER_APPLICATION_APPROVED,
                Audience.user(data.applicantUserId()), data.applicationId(),
                Payload.instant(data.approvedAt(), "approvedAt"), Map.of("companyName", data.companyName()));
    }

    private static NotificationDraft rejected(Rejected data) {
        return new NotificationDraft(NotificationType.SELLER_APPLICATION_REJECTED,
                Audience.user(data.applicantUserId()), data.applicationId(),
                Payload.instant(data.rejectedAt(), "rejectedAt"), Map.of("reason", data.reason()));
    }

    record Submitted(UUID applicationId, String companyName, String country, String submittedAt) {
        Submitted {
            Payload.required(applicationId, "applicationId");
            Payload.text(companyName, "companyName");
            Payload.text(country, "country");
        }
    }

    record Approved(UUID applicationId, UUID applicantUserId, String companyName, String approvedAt) {
        Approved {
            Payload.required(applicationId, "applicationId");
            Payload.required(applicantUserId, "applicantUserId");
            Payload.text(companyName, "companyName");
        }
    }

    record Rejected(UUID applicationId, UUID applicantUserId, String reason, String rejectedAt) {
        Rejected {
            Payload.required(applicationId, "applicationId");
            Payload.required(applicantUserId, "applicantUserId");
            Payload.text(reason, "reason");
        }
    }
}
