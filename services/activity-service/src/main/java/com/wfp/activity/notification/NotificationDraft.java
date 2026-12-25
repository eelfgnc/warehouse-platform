package com.wfp.activity.notification;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * What one event turns into, before the text is rendered.
 *
 * @param bodyVariant suffix of the body template if the type has several texts, otherwise null
 * @param linkId      ID of the linked resource (its type follows from {@code type})
 * @param occurredAt  business time from the payload
 * @param values      the values of the template placeholders: only what the seller or applicant may read
 */
record NotificationDraft(NotificationType type, String bodyVariant, Audience audience, UUID linkId,
                         Instant occurredAt, Map<String, String> values) {

    NotificationDraft(NotificationType type, Audience audience, UUID linkId, Instant occurredAt,
                      Map<String, String> values) {
        this(type, null, audience, linkId, occurredAt, values);
    }
}
